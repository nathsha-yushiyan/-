package com.machining.aps.importer;

import com.machining.aps.importer.ParsedImport.Cell;
import com.machining.aps.importer.ParsedImport.Row;
import com.machining.aps.importer.WorkbookSheetReader.SheetData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 技术工时统计-参考.xlsm 的「Sheet1 (3)」工时定额卡片原生布局：
 * 第一行是主表头（序号、图片展示、图号、名称、材料、财务审核工时，以及按订单数量
 * 10/15/.../100 分组的定额桶），第二行是每个桶的四列子表头
 * （加工机台 | 加工工序内容 | 首件调试准备工时 | 单件加工时间）。
 * 抽取规则：
 * <ul>
 *   <li>图号 → routeCode，名称 → productName（名称缺失时回退图号，行级告警）；</li>
 *   <li>每个机台/工序非空的定额桶展开为一道工序，序号在产品内递增；</li>
 *   <li>加工机台是工艺组（钳工/龙门/长桁机/CNC/质量/库房），写入 operationGroup；
 *       不写入 equipmentCode，避免与设备主数据编码冲突；</li>
 *   <li>质量（检验）、库房（入库）也作为工序导入，可在预览中删除或在工艺页维护；</li>
 *   <li>原表无产线列，新工艺路线使用 native.defaultLineCode 指定的产线。</li>
 * </ul>
 */
final class NativeQuotaLayout implements NativeLayout {

    @Override
    public boolean matches(ImportType type, List<SheetData> sheets) {
        if (type != ImportType.ROUTE_HOURS) {
            return false;
        }
        for (SheetData sheet : sheets) {
            if (sheet.rows().size() < 2) {
                continue;
            }
            List<Map.Entry<Integer, List<Cell>>> entries = NativeSheetSupport.entries(sheet);
            String r1 = joined(entries, 0);
            String r2 = entries.size() > 1 ? joined(entries, 1) : "";
            if (r1.contains("图号") && r1.contains("财务审核工时")
                    && r2.contains("加工机台") && r2.contains("加工工序内容")
                    && (r2.contains("首件调试") || r2.contains("准备工时"))
                    && r2.contains("单件加工时间")) {
                return true;
            }
        }
        return false;
    }

    @Override
    public ParsedImport.File extract(ImportType type, String fileKind,
                                     List<SheetData> sheets, NativeImportOptions options) {
        List<Row> rows = new ArrayList<>();
        List<String> availableHeaders = List.of(
                "序号", "图号", "名称", "材料牌号", "材料规格",
                "加工机台", "加工工序内容", "首件调试（准备工时）", "单件加工时间");
        Map<String, String> fieldSources = new LinkedHashMap<>();
        fieldSources.put("routeCode", "图号");
        fieldSources.put("productName", "名称（缺失时回退图号）");
        fieldSources.put("operationGroup", "加工机台（工艺组）");
        fieldSources.put("operationName", "加工工序内容");
        fieldSources.put("setupMinutes", "首件调试（准备工时），分钟");
        fieldSources.put("unitMinutes", "单件加工时间，分钟");
        fieldSources.put("lineCode", "native.defaultLineCode");
        List<String> warnings = new ArrayList<>();
        warnings.add("识别为厂家原生工时定额卡片：每个加工机台/工序桶展开为一道工序");
        warnings.add("加工机台（钳工/龙门/长桁机/CNC/质量/库房）按工艺组导入，不绑定具体设备编码");
        warnings.add("质量检验、库房入库也作为工序导入，如不需要可在预览中取消或在工艺页删除");
        if (options.defaultLineCode() != null && !options.defaultLineCode().isBlank()) {
            warnings.add("新工艺路线将挂到产线 " + options.defaultLineCode() + "，请确认该产线已存在");
        } else {
            warnings.add("未指定默认产线：若图号对应工艺路线不存在，提交会被拒绝；"
                    + "请在导入参数 native.defaultLineCode 中填写产线编码");
        }

        for (SheetData sheet : sheets) {
            List<Map.Entry<Integer, List<Cell>>> entries = NativeSheetSupport.entries(sheet);
            if (entries.size() < 3) {
                continue;
            }
            List<Cell> mainHeader = entries.get(0).getValue();
            List<Cell> subHeader = entries.get(1).getValue();
            if (!contains(mainHeader, "图号") || !contains(mainHeader, "财务审核工时")) {
                continue;
            }
            int colDrawing = findColumn(mainHeader, "图号");
            int colName = findColumn(mainHeader, "名称");
            int colMaterial = findColumn(mainHeader, "材料牌号");
            int colSpec = findColumn(mainHeader, "材料规格");
            // 所有“加工机台”子表头位置即定额桶起点
            List<Integer> bucketStarts = new ArrayList<>();
            int subMax = subHeader.size();
            for (int c = 0; c < subMax; c++) {
                String text = NativeSheetSupport.clean(ImportColumns.textAt(subHeader, c));
                if ("加工机台".equals(text)) {
                    bucketStarts.add(c);
                }
            }
            if (bucketStarts.isEmpty()) {
                continue;
            }

            for (int i = 2; i < entries.size(); i++) {
                int rowIndex = entries.get(i).getKey();
                List<Cell> values = entries.get(i).getValue();
                String drawing = cleanAt(values, colDrawing);
                if (drawing == null) {
                    continue;
                }
                String product = cleanAt(values, colName);
                String material = cleanAt(values, colMaterial);
                String materialSpec = cleanAt(values, colSpec);

                int seq = 0;
                for (int start : bucketStarts) {
                    String machine = cleanAt(values, start);
                    String operation = cleanAt(values, start + 1);
                    String setup = cleanAt(values, start + 2);
                    String unit = cleanAt(values, start + 3);
                    if (machine == null && operation == null && setup == null && unit == null) {
                        continue;
                    }
                    seq++;
                    Map<String, Object> raw = new LinkedHashMap<>();
                    raw.put("图号", drawing);
                    if (product != null) {
                        raw.put("名称", product);
                    }
                    if (material != null) {
                        raw.put("材料牌号", material);
                    }
                    if (materialSpec != null) {
                        raw.put("材料规格", materialSpec);
                    }
                    raw.put("加工机台", machine != null ? machine : "");
                    raw.put("加工工序内容", operation != null ? operation : "");
                    if (setup != null) {
                        raw.put("首件调试（准备工时）", setup);
                    }
                    if (unit != null) {
                        raw.put("单件加工时间", unit);
                    }
                    Row row = ImportRowAssembler.nativeRow(type, sheet.name(), rowIndex + 1, raw);
                    row.normalized.put("routeCode", drawing);
                    row.normalized.put("productName", product != null ? product : drawing);
                    if (product == null) {
                        row.warnings.add("名称缺失，已用图号 " + drawing + " 作为产品名称");
                    }
                    row.normalized.put("seqNo", Integer.toString(seq));
                    if (machine != null) {
                        row.normalized.put("operationGroup", machine);
                    }
                    if (operation != null) {
                        row.normalized.put("operationName", operation);
                    }
                    if (setup != null) {
                        row.normalized.put("setupMinutes", setup);
                    }
                    if (unit != null) {
                        row.normalized.put("unitMinutes", unit);
                    }
                    if (options.defaultLineCode() != null && !options.defaultLineCode().isBlank()) {
                        row.normalized.put("lineCode", options.defaultLineCode());
                    }
                    if (machine == null && operation == null) {
                        row.errors.add("加工机台与加工工序内容均为空，无法构成工序");
                    }
                    if (machine != null && ("质量".equals(machine) || "库房".equals(machine))) {
                        row.warnings.add(machine + " 类非机加工序（"
                                + (operation != null ? operation : "") + "），如不需要请取消该行");
                    }
                    ImportRowAssembler.validateNativeRow(type, row);
                    rows.add(row);
                }
            }
        }
        return ImportRowAssembler.build(type, fileKind, rows, availableHeaders, fieldSources, warnings);
    }

    private static String joined(List<Map.Entry<Integer, List<Cell>>> entries, int index) {
        StringBuilder builder = new StringBuilder();
        for (Cell cell : entries.get(index).getValue()) {
            if (cell != null && cell.text() != null) {
                builder.append(cell.text());
            }
        }
        return builder.toString();
    }

    private static boolean contains(List<Cell> row, String piece) {
        return findColumn(row, piece) >= 0;
    }

    private static int findColumn(List<Cell> row, String piece) {
        for (int c = 0; c < row.size(); c++) {
            String text = ImportColumns.textAt(row, c);
            if (text != null && text.contains(piece)) {
                return c;
            }
        }
        return -1;
    }

    private static String cleanAt(List<Cell> values, int column) {
        return column < 0 ? null : NativeSheetSupport.clean(ImportColumns.textAt(values, column));
    }
}
