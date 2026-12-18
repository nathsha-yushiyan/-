package com.machining.aps.importer;

import com.machining.aps.importer.ParsedImport.Cell;
import com.machining.aps.importer.ParsedImport.Row;
import com.machining.aps.importer.WorkbookSheetReader.SheetData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 现有人员技能等级划分.xlsx 原生布局：
 * 合并标题行 + “序号|部门|工种|姓名|从业年限|技能水平定级”。
 * 部门列是合并单元格（读取器已向下填充），且存在“车 铣 恒 温 车 间”“技\n术”这类排版需清理；
 * 原表没有人员编号，由导入器按行顺序生成 P001、P002……（可用 native.personCodePrefix 改前缀）。
 */
final class NativePersonnelLayout implements NativeLayout {

    @Override
    public boolean matches(ImportType type, List<SheetData> sheets) {
        if (type != ImportType.PERSON) {
            return false;
        }
        for (SheetData sheet : sheets) {
            int header = NativeSheetSupport.findHeaderRow(sheet, 6, "姓名", "工种");
            if (header >= 0 && (headerContains(sheet, header, "技能水平")
                    || headerContains(sheet, header, "从业年限")
                    || headerContains(sheet, header, "部门"))) {
                return true;
            }
        }
        return false;
    }

    @Override
    public ParsedImport.File extract(ImportType type, String fileKind,
                                     List<SheetData> sheets, NativeImportOptions options) {
        List<Row> rows = new ArrayList<>();
        List<String> availableHeaders = new ArrayList<>();
        Map<String, String> fieldSources = new LinkedHashMap<>(Map.of(
                "code", "按行顺序生成的人员编号",
                "name", "姓名",
                "skillLevel", "技能水平定级"));
        List<String> warnings = new ArrayList<>();
        warnings.add("识别为厂家原生人员技能表：人员编号按行顺序自动生成（"
                + options.personCodePrefix() + "001 起），部门/工种/从业年限保留在原始记录中");
        if (options.desensitize()) {
            warnings.add("已开启脱敏：人员姓名仅保留姓氏");
        }

        int sequence = 0;
        for (SheetData sheet : sheets) {
            int header = NativeSheetSupport.findHeaderRow(sheet, 6, "姓名", "工种");
            if (header < 0) {
                continue;
            }
            List<Cell> headerRow = sheet.rows().get(header);
            int colName = columnOf(headerRow, "姓名");
            int colLevel = columnOfContains(headerRow, "技能水平");
            int colDept = columnOf(headerRow, "部门");
            int colJob = columnOf(headerRow, "工种");
            if (availableHeaders.isEmpty()) {
                for (Cell cell : headerRow) {
                    if (cell != null && cell.text() != null && !cell.text().isBlank()) {
                        availableHeaders.add(cell.text().trim());
                    }
                }
            }

            List<Map.Entry<Integer, List<Cell>>> entries = NativeSheetSupport.entries(sheet);
            for (int i = header + 1; i < entries.size(); i++) {
                int rowIndex = entries.get(i).getKey();
                List<Cell> values = entries.get(i).getValue();
                String rawName = NativeSheetSupport.clean(ImportColumns.textAt(values, colName));
                if (rawName == null) {
                    continue;
                }
                // 跳过误把“姓名”当数据行的情况
                if ("姓名".equals(rawName)) {
                    continue;
                }
                String department = colDept >= 0
                        ? NativeSheetSupport.squeeze(ImportColumns.textAt(values, colDept)) : null;
                String job = colJob >= 0
                        ? NativeSheetSupport.clean(ImportColumns.textAt(values, colJob)) : null;
                String level = colLevel >= 0
                        ? NativeSheetSupport.clean(ImportColumns.textAt(values, colLevel)) : null;
                Map<String, Object> raw = rawJson(headerRow, values, department, options.desensitize());
                String storedName = options.desensitize()
                        ? NativeSheetSupport.maskName(rawName) : rawName;

                sequence++;
                Row row = ImportRowAssembler.nativeRow(type, sheet.name(), rowIndex + 1, raw);
                row.normalized.put("code", String.format("%s%03d", options.personCodePrefix(), sequence));
                row.normalized.put("name", storedName);
                if (level != null) {
                    row.normalized.put("skillLevel", level);
                    if (!level.equals("高级") && !level.equals("中级") && !level.equals("初级")) {
                        row.warnings.add("技能水平“" + level + "”不是标准的 高级/中级/初级，已按原文保留");
                    }
                }
                if (department != null || job != null) {
                    row.warnings.add("部门/工种未写入人员主数据（人员模型只有技能等级字段），原值保留在原始记录");
                }
                ImportRowAssembler.validateNativeRow(type, row);
                rows.add(row);
            }
        }

        return ImportRowAssembler.build(type, fileKind, rows, availableHeaders, fieldSources, warnings);
    }

    private static boolean headerContains(SheetData sheet, int headerRow, String text) {
        List<Cell> row = sheet.rows().get(headerRow);
        for (Cell cell : row) {
            if (cell != null && cell.text() != null && cell.text().contains(text)) {
                return true;
            }
        }
        return false;
    }

    private static int columnOf(List<Cell> headerRow, String header) {
        for (int c = 0; c < headerRow.size(); c++) {
            String text = ImportColumns.textAt(headerRow, c);
            if (text != null && text.trim().equals(header)) {
                return c;
            }
        }
        return -1;
    }

    private static int columnOfContains(List<Cell> headerRow, String headerPart) {
        for (int c = 0; c < headerRow.size(); c++) {
            String text = ImportColumns.textAt(headerRow, c);
            if (text != null && text.contains(headerPart)) {
                return c;
            }
        }
        return -1;
    }

    private static Map<String, Object> rawJson(List<Cell> headerRow, List<Cell> values,
                                               String cleanedDepartment, boolean desensitize) {
        Map<String, Object> raw = new LinkedHashMap<>();
        for (int c = 0; c < values.size(); c++) {
            String text = ImportColumns.textAt(values, c);
            if (text == null || text.isBlank()) {
                continue;
            }
            String header = ImportColumns.textAt(headerRow, c);
            if (header == null || header.isBlank()) {
                header = "未命名列(" + ImportColumns.columnName(c) + ")";
            }
            String value = text.trim();
            if (desensitize && header.contains("姓名")) {
                value = NativeSheetSupport.maskName(value);
            }
            raw.put(header.trim(), value);
        }
        if (cleanedDepartment != null && raw.containsKey("部门")) {
            raw.put("部门", cleanedDepartment);
        }
        return raw;
    }
}
