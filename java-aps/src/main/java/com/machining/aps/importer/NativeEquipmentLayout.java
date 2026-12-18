package com.machining.aps.importer;

import com.machining.aps.importer.ParsedImport.Cell;
import com.machining.aps.importer.ParsedImport.Row;
import com.machining.aps.importer.WorkbookSheetReader.SheetData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 设备清单2509.xls / 主要设备清单-YM2612.xls 原生布局：
 * 标题行 + “序号|设备名称|设备编号|品牌|数量|设备型号|行程范围|备注[|隶属车间]”。
 * 设备编号会出现 “YM-SC-CNC06、08”“L07/08” 这类合并编号，需要展开成多台设备。
 */
final class NativeEquipmentLayout implements NativeLayout {

    private static final Pattern TRAILING_DIGITS = Pattern.compile("^(.*?)(\\d+)$");
    private static final Pattern METER_SIZE = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*米\\s*(\\d)?");

    @Override
    public boolean matches(ImportType type, List<SheetData> sheets) {
        if (type != ImportType.EQUIPMENT) {
            return false;
        }
        for (SheetData sheet : sheets) {
            int header = NativeSheetSupport.findHeaderRow(sheet, 6, "设备名称", "设备编号");
            if (header >= 0 && (headerContains(sheet, header, "行程范围")
                    || headerContains(sheet, header, "品牌")
                    || headerContains(sheet, header, "隶属车间"))) {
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
        Map<String, String> fieldSources = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        warnings.add("识别为厂家原生设备清单：合并编号（如 YM-SC-CNC06、08）已自动展开为多台设备");
        boolean precisionWarned = false;

        for (SheetData sheet : sheets) {
            int header = NativeSheetSupport.findHeaderRow(sheet, 6, "设备名称", "设备编号");
            if (header < 0) {
                continue;
            }
            List<Cell> headerRow = sheet.rows().get(header);
            int colName = columnOf(headerRow, "设备名称");
            int colCode = columnOf(headerRow, "设备编号");
            int colBrand = columnOf(headerRow, "品牌");
            int colQty = columnOf(headerRow, "数量");
            int colModel = columnOf(headerRow, "设备型号");
            int colTravel = columnOf(headerRow, "行程范围");
            int colRemark = columnOf(headerRow, "备注");
            int colWorkshop = columnOf(headerRow, "隶属车间");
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
                String rawCode = NativeSheetSupport.clean(ImportColumns.textAt(values, colCode));
                String name = NativeSheetSupport.clean(ImportColumns.textAt(values, colName));
                if (rawCode == null && name == null) {
                    continue;
                }
                Map<String, Object> raw = rawJson(headerRow, values);
                if (rawCode == null) {
                    Row row = ImportRowAssembler.nativeRow(type, sheet.name(), rowIndex + 1, raw);
                    row.errors.add("必填值为空：设备编号");
                    rows.add(row);
                    continue;
                }
                List<String> codes = expandCodes(rawCode);
                int declaredQty = colQty >= 0 ? NativeSheetSupport.parseIntOrZero(
                        ImportColumns.textAt(values, colQty)) : 0;
                String model = colModel >= 0
                        ? NativeSheetSupport.clean(ImportColumns.textAt(values, colModel)) : null;
                String brand = colBrand >= 0
                        ? NativeSheetSupport.clean(ImportColumns.textAt(values, colBrand)) : null;
                String travel = colTravel >= 0
                        ? NativeSheetSupport.clean(ImportColumns.textAt(values, colTravel)) : null;
                String remark = colRemark >= 0
                        ? NativeSheetSupport.clean(ImportColumns.textAt(values, colRemark)) : null;
                String workshop = colWorkshop >= 0
                        ? NativeSheetSupport.clean(ImportColumns.textAt(values, colWorkshop)) : null;
                String spec = joinSpec(brand, model);
                String maxSize = inferMaxSize(name, travel);
                String group = inferGroup(name);
                if (!precisionWarned && remark != null && remark.contains("加工精度")) {
                    warnings.add("备注中的加工精度信息当前导入模型不支持写入，请在设备管理页手工维护精度等级");
                    precisionWarned = true;
                }

                for (String code : codes) {
                    Row row = ImportRowAssembler.nativeRow(type, sheet.name(), rowIndex + 1, raw);
                    row.normalized.put("code", code);
                    row.normalized.put("name", name == null ? code : name);
                    row.normalized.put("machineGroup", group);
                    if (spec != null) {
                        row.normalized.put("spec", spec);
                    }
                    if (maxSize != null) {
                        row.normalized.put("maxSize", maxSize);
                    } else {
                        row.warnings.add("未识别行程范围，新增设备默认按 small；如不符请在设备页调整");
                    }
                    if (workshop != null) {
                        String lineCode = options.lineCodeFor(workshop);
                        if (lineCode != null && !lineCode.isBlank()) {
                            row.normalized.put("lineCodes", lineCode);
                            if (lineCode.equals(workshop.replaceAll("\\s+", ""))) {
                                row.warnings.add("隶属车间按名称直接作为产线编码：“" + lineCode
                                        + "”；如系统产线编码不同，请用 mappingJson.native.lineCodeMap 映射或先建产线");
                            }
                        }
                    }
                    if (declaredQty > 0 && declaredQty != codes.size()) {
                        row.warnings.add("编号展开为 " + codes.size() + " 台，与表内数量 " + declaredQty
                                + " 不一致，已按编号展开导入，请核对");
                    }
                    ImportRowAssembler.validateNativeRow(type, row);
                    rows.add(row);
                }
            }
        }

        fieldSources.put("code", "设备编号");
        fieldSources.put("name", "设备名称");
        fieldSources.put("machineGroup", "设备名称（按机型推导）");
        fieldSources.put("spec", "品牌+设备型号");
        fieldSources.put("maxSize", "行程范围/设备名称（按尺寸推导）");
        fieldSources.put("lineCodes", "隶属车间");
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

    /**
     * 展开合并编号：
     * “YM-SC-CNC06、08”→ CNC06/CNC08；“L07/08”→ L07/L08；“K01、02、03”→ K01/K02/K03。
     * 后缀不是纯数字时（如换了字母段），拼到基础编号的数字前缀上。
     */
    static List<String> expandCodes(String rawCode) {
        String normalized = rawCode.replace('／', '/').replace('，', '、').trim();
        if (!normalized.contains("、") && !normalized.contains("/")) {
            return List.of(normalized);
        }
        String[] parts = normalized.split("[、/]");
        String base = parts[0].trim();
        List<String> result = new ArrayList<>();
        result.add(base);
        Matcher matcher = TRAILING_DIGITS.matcher(base);
        if (!matcher.matches()) {
            for (int i = 1; i < parts.length; i++) {
                String suffix = parts[i].trim();
                if (!suffix.isEmpty()) {
                    result.add(suffix);
                }
            }
            return result;
        }
        String prefix = matcher.group(1);
        int width = matcher.group(2).length();
        for (int i = 1; i < parts.length; i++) {
            String suffix = parts[i].trim();
            if (suffix.isEmpty()) {
                continue;
            }
            if (suffix.matches("\\d+")) {
                String padded = suffix.length() >= width ? suffix
                        : "0".repeat(width - suffix.length()) + suffix;
                result.add(prefix + padded);
            } else {
                result.add(prefix + suffix);
            }
        }
        return result.stream().distinct().toList();
    }

    static String inferGroup(String name) {
        if (name == null) {
            return "通用设备";
        }
        if (name.contains("五轴")) {
            return "五轴加工中心";
        }
        if (name.contains("四轴")) {
            return "四轴加工中心";
        }
        if (name.contains("车铣复合")) {
            return "车铣复合";
        }
        if (name.contains("龙门")) {
            return "龙门加工中心";
        }
        if (name.contains("长桁")) {
            return "长桁加工中心";
        }
        if (name.contains("重切")) {
            return "重切加工中心";
        }
        if (name.contains("加工中心")) {
            return "加工中心";
        }
        if (name.contains("排刀车")) {
            return "排刀车床";
        }
        if (name.contains("车")) {
            return "车床";
        }
        if (name.contains("珩磨")) {
            return "珩磨机";
        }
        if (name.contains("磨")) {
            return "磨床";
        }
        if (name.contains("铣")) {
            return "铣床";
        }
        if (name.contains("锯")) {
            return "锯床";
        }
        if (name.contains("钻")) {
            return "钻床";
        }
        if (name.contains("攻丝")) {
            return "攻丝机";
        }
        if (name.contains("磨刀")) {
            return "磨刀机";
        }
        if (name.contains("剪板")) {
            return "剪板机";
        }
        if (name.contains("空压机")) {
            return "空压机";
        }
        return "通用设备";
    }

    static String inferMaxSize(String name, String travel) {
        if (name != null && (name.contains("长桁") || name.contains("龙门"))) {
            return "long";
        }
        Integer maxMm = parseMaxMillimeters(travel);
        if (maxMm == null) {
            return null;
        }
        if (maxMm >= 2000) {
            return "long";
        }
        if (maxMm >= 800) {
            return "medium";
        }
        return "small";
    }

    private static Integer parseMaxMillimeters(String travel) {
        if (travel == null || travel.isBlank()) {
            return null;
        }
        int max = -1;
        Matcher meter = METER_SIZE.matcher(travel);
        while (meter.find()) {
            double meters = Double.parseDouble(meter.group(1));
            if (meter.group(2) != null) {
                meters += Double.parseDouble(meter.group(2)) / 10.0d;
            }
            max = Math.max(max, (int) Math.round(meters * 1000));
        }
        Matcher numbers = Pattern.compile("\\d{2,5}").matcher(travel);
        while (numbers.find()) {
            int value = Integer.parseInt(numbers.group());
            if (value >= 50 && value <= 2000) {
                max = Math.max(max, value);
            }
        }
        return max < 0 ? null : max;
    }

    private static String joinSpec(String brand, String model) {
        String b = brand == null ? "" : brand.trim();
        String m = model == null ? "" : model.trim();
        if (b.isEmpty() && m.isEmpty()) {
            return null;
        }
        String spec = b.isEmpty() ? m : b + " " + m;
        return spec.length() > 128 ? spec.substring(0, 128) : spec;
    }

    private static Map<String, Object> rawJson(List<Cell> headerRow, List<Cell> values) {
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
            raw.put(header.trim(), text.trim());
        }
        return raw;
    }
}
