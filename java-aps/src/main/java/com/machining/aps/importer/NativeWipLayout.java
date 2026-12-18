package com.machining.aps.importer;

import com.machining.aps.importer.ParsedImport.Cell;
import com.machining.aps.importer.ParsedImport.Row;
import com.machining.aps.importer.WorkbookSheetReader.SheetData;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 生产在制总表参考.xlsx（生产总表）与技术工时统计-参考.xlsm 的 Sheet1 台账原生布局：
 * 两行（或三行）合并表头 + 在制数据。只导入尚未完成、未交付/退料/取消的在制行：
 * <ul>
 *   <li>订单编号大量缺失：回退用生产编号作为客户订单号（行级告警）；</li>
 *   <li>零件名称缺失：回退用零件图号作为产品名称（行级告警）；</li>
 *   <li>要求交期缺失：回退用下单日期（行级告警）；</li>
 *   <li>原表没有尺寸列：按零件名称/图号关键字粗推（长桁、梁 → long，其余 medium），请在设备页/订单页核对；</li>
 *   <li>质量编号/系列号在脱敏模式下掩码，客户编号保留。</li>
 * </ul>
 */
final class NativeWipLayout implements NativeLayout {

    private static final List<String> DEAD_STATUSES = List.of("已交付", "已退料", "已取消");

    @Override
    public boolean matches(ImportType type, List<SheetData> sheets) {
        if (type != ImportType.WIP_ORDER) {
            return false;
        }
        for (SheetData sheet : sheets) {
            List<String> headers = NativeSheetSupport.joinHeaders(sheet,
                    firstRow(sheet), firstRow(sheet) + Math.min(4, sheet.rows().size() - 1));
            // 必须同时出现标准模板里没有的原表特征列，避免误伤按标准模板填的数据
            boolean nativeMarker = headers.stream().anyMatch(h -> {
                String norm = NativeSheetSupport.norm(h);
                return norm.contains("下单日期") || norm.contains("质量编号")
                        || norm.contains("在制品状态") || norm.contains("交付状态")
                        || norm.contains("实际交付日期");
            });
            if (nativeMarker && containsJoined(headers, "生产编号", "未完成数量")) {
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
        warnings.add("识别为厂家原生在制台账：仅导入未完成数量大于 0 且未交付/退料/取消的行");
        warnings.add("订单编号缺失时回退使用生产编号；零件名称缺失时回退使用零件图号；尺寸按名称/图号关键字粗推，请提交前核对");
        if (options.desensitize()) {
            warnings.add("已开启脱敏：质量编号/系列号已掩码，客户编号保留");
        }
        int skippedFinished = 0;
        int skippedBlank = 0;

        for (SheetData sheet : sheets) {
            int from = firstRow(sheet);
            int bandEnd = Math.min(from + 4, sheet.rows().size()) - 1;
            // 表头带只取真正含表头文字的行
            int lastHeaderRow = from;
            List<Map.Entry<Integer, List<Cell>>> entries = NativeSheetSupport.entries(sheet);
            for (int i = 0; i < Math.min(6, entries.size()); i++) {
                String joined = String.join("", toStringList(entries.get(i).getValue()));
                if (joined.contains("生产编号") || joined.contains("未完成数量") || joined.contains("下单日期")) {
                    lastHeaderRow = Math.max(lastHeaderRow, entries.get(i).getKey());
                }
            }
            List<String> headers = NativeSheetSupport.joinHeaders(sheet, from, lastHeaderRow);
            int colProduction = findHeader(headers, "生产编号");
            if (colProduction < 0 || findHeader(headers, "未完成数量") < 0) {
                continue;
            }
            int colOrder = findHeader(headers, "订单编号");
            int colOrderDate = findHeader(headers, "下单日期");
            int colDrawing = findHeader(headers, "零件图号");
            int colProduct = findHeader(headers, "零件名称");
            if (colProduct < 0) {
                colProduct = findHeaderExact(headers, "名称");
            }
            int colQuality = findHeader(headers, "质量编号");
            int colQty = findQuantityColumn(headers);
            int colRemaining = findHeader(headers, "未完成数量");
            // 主表列“已报计划交付日期”最可靠；右侧扩展区的“要求交期”在实际录入中
            // 常与材料列错位（材料牌号被填进交期列），仅在值确实像日期时才采用。
            int colDue = findHeader(headers, "已报计划交付日期");
            if (colDue < 0) {
                colDue = findHeaderExact(headers, "计划交付日期");
            }
            int colDueLoose = findHeader(headers, "要求交期");
            int colStatus = findHeader(headers, "交付状态");
            if (colStatus < 0) {
                colStatus = findHeader(headers, "完成状态");
            }
            if (availableHeaders.isEmpty()) {
                availableHeaders.addAll(headers.stream().filter(h -> !h.isBlank()).toList());
            }

            for (int i = lastHeaderRow + 1; i < entries.size(); i++) {
                int rowIndex = entries.get(i).getKey();
                List<Cell> values = entries.get(i).getValue();
                String productionNo = clean(values, colProduction);
                if (productionNo == null || "生产编号".equals(productionNo)) {
                    continue;
                }
                String drawing = clean(values, colDrawing);
                String product = clean(values, colProduct);
                String qtyText = clean(values, colQty);
                String remainingText = clean(values, colRemaining);
                // 台账父行（YM26-001）本身不带图号/数量等子字段，跳过
                if (drawing == null && product == null && qtyText == null && remainingText == null) {
                    skippedBlank++;
                    continue;
                }
                String status = clean(values, colStatus);
                if (status != null && DEAD_STATUSES.stream().anyMatch(status::contains)) {
                    skippedFinished++;
                    continue;
                }
                int remaining = remainingText == null ? -1
                        : NativeSheetSupport.parseIntOrZero(remainingText);
                if (remaining == 0) {
                    skippedFinished++;
                    continue;
                }

                Map<String, Object> raw = rawJson(headers, values, colQuality, options.desensitize());
                Row row = ImportRowAssembler.nativeRow(type, sheet.name(), rowIndex + 1, raw);
                row.normalized.put("productionNo", productionNo);

                String orderNo = clean(values, colOrder);
                row.normalized.put("customerOrderNo", orderNo != null ? orderNo : productionNo);
                if (orderNo == null) {
                    row.warnings.add("订单编号缺失，已用生产编号 " + productionNo + " 作为客户订单号");
                }
                String productName = product != null ? product : drawing;
                if (productName != null) {
                    row.normalized.put("productName", productName);
                }
                if (product == null && drawing != null) {
                    row.warnings.add("零件名称缺失，已用零件图号 " + drawing + " 作为产品名称");
                }
                if (qtyText != null) {
                    row.normalized.put("qty", qtyText);
                } else if (remaining > 0) {
                    row.normalized.put("qty", Integer.toString(remaining));
                    row.warnings.add("订单总数量缺失，已按未完成数量 " + remaining + " 作为订单数量");
                }
                if (remaining > 0) {
                    row.normalized.put("remainingQty", Integer.toString(remaining));
                }
                String due = clean(values, colDue);
                if (due != null && !looksLikeDate(due)) {
                    row.warnings.add("计划交付日期列的值“" + due
                            + "”不是可识别日期，已忽略，请在预览中手工填写交期");
                    due = null;
                }
                if (due == null && colDueLoose >= 0) {
                    String loose = clean(values, colDueLoose);
                    if (looksLikeDate(loose)) {
                        due = loose;
                    } else if (loose != null) {
                        row.warnings.add("右侧“要求交期”列的值“" + loose
                                + "”不像日期（原表录入可能错位），已忽略，请在预览中手工核对交期");
                    }
                }
                String orderDate = clean(values, colOrderDate);
                String effectiveDue = due != null ? due : orderDate;
                if (effectiveDue != null) {
                    row.normalized.put("dueAt", effectiveDue);
                }
                if (due == null && orderDate != null) {
                    row.warnings.add("要求交期缺失，已用下单日期 " + orderDate + " 作为要求交期");
                }
                if (drawing != null) {
                    row.normalized.put("drawingNo", drawing);
                }
                String size = inferSize(product, drawing);
                row.normalized.put("sizeCode", size);
                if ("medium".equals(size) && !looksLong(product) && !looksLong(drawing)) {
                    row.warnings.add("原表无尺寸列，已默认 medium，请核对工件尺寸");
                } else {
                    row.warnings.add("原表无尺寸列，已按名称/图号推定为 " + size + "，请核对工件尺寸");
                }
                ImportRowAssembler.validateNativeRow(type, row);
                rows.add(row);
            }
        }

        if (skippedFinished > 0) {
            warnings.add("已过滤已完成/已交付/已退料/已取消行 " + skippedFinished + " 行");
        }
        if (skippedBlank > 0) {
            warnings.add("已过滤无图号无数量的台账父行 " + skippedBlank + " 行");
        }
        fieldSources.put("productionNo", "生产编号");
        fieldSources.put("customerOrderNo", "订单编号（缺失时回退生产编号）");
        fieldSources.put("productName", "零件名称（缺失时回退零件图号）");
        fieldSources.put("qty", "数量-订单总数");
        fieldSources.put("remainingQty", "未完成数量");
        fieldSources.put("dueAt", "要求交期（缺失时回退下单日期）");
        fieldSources.put("drawingNo", "零件图号");
        fieldSources.put("sizeCode", "按名称/图号推定");
        return ImportRowAssembler.build(type, fileKind, rows, availableHeaders, fieldSources, warnings);
    }

    private static int firstRow(SheetData sheet) {
        return sheet.rows().firstKey();
    }

    private static String clean(List<Cell> values, int column) {
        return column < 0 ? null : NativeSheetSupport.clean(ImportColumns.textAt(values, column));
    }

    private static boolean containsJoined(List<String> headers, String... pieces) {
        for (String piece : pieces) {
            boolean found = false;
            for (String header : headers) {
                if (NativeSheetSupport.norm(header).contains(NativeSheetSupport.norm(piece))) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    private static int findHeader(List<String> headers, String piece) {
        for (int c = 0; c < headers.size(); c++) {
            String norm = NativeSheetSupport.norm(headers.get(c));
            if (norm.contains(NativeSheetSupport.norm(piece))) {
                return c;
            }
        }
        return -1;
    }

    /** 精确匹配（拼接表头归一化后相等），避免“已报计划交付日期”抢占“计划交付日期”。 */
    private static int findHeaderExact(List<String> headers, String text) {
        String target = NativeSheetSupport.norm(text);
        for (int c = 0; c < headers.size(); c++) {
            if (NativeSheetSupport.norm(headers.get(c)).equals(target)) {
                return c;
            }
        }
        return -1;
    }

    private static int findQuantityColumn(List<String> headers) {
        // 优先“数量/订单总数”这一类，排除未完成数量。
        for (int c = 0; c < headers.size(); c++) {
            String norm = NativeSheetSupport.norm(headers.get(c));
            if (norm.contains("订单总数") || (norm.contains("数量") && norm.contains("总数"))) {
                return c;
            }
        }
        for (int c = 0; c < headers.size(); c++) {
            String norm = NativeSheetSupport.norm(headers.get(c));
            if (norm.equals("数量") || (norm.contains("数量") && !norm.contains("未完成")
                    && !norm.contains("完成") && !norm.contains("工时"))) {
                return c;
            }
        }
        return -1;
    }

    /** 读表器把日期单元格转成 ISO 文本、日期序列值转成纯数字，其余字符串都不像日期。 */
    private static boolean looksLikeDate(String text) {
        if (text == null) {
            return false;
        }
        String t = text.trim();
        return t.matches("\\d{4}-\\d{2}-\\d{2}.*") || t.matches("\\d{5,6}(\\.\\d+)?");
    }

    private static boolean looksLong(String text) {
        if (text == null) {
            return false;
        }
        return text.contains("长桁") || text.contains("梁");
    }

    private static String inferSize(String product, String drawing) {
        return looksLong(product) || looksLong(drawing) ? "long" : "medium";
    }

    private static List<String> toStringList(List<Cell> row) {
        List<String> texts = new ArrayList<>();
        for (Cell cell : row) {
            if (cell != null && cell.text() != null) {
                texts.add(cell.text());
            }
        }
        return texts;
    }

    private static Map<String, Object> rawJson(List<String> headers, List<Cell> values,
                                               int colQuality, boolean desensitize) {
        Map<String, Object> raw = new LinkedHashMap<>();
        for (int c = 0; c < values.size(); c++) {
            String text = ImportColumns.textAt(values, c);
            if (text == null || text.isBlank()) {
                continue;
            }
            String header = c < headers.size() && !headers.get(c).isBlank()
                    ? headers.get(c) : "未命名列(" + ImportColumns.columnName(c) + ")";
            String value = text.trim();
            if (desensitize && c == colQuality) {
                value = NativeSheetSupport.maskSerial(value);
            }
            raw.put(header, value);
        }
        return raw;
    }
}
