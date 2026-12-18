package com.machining.aps.importer;

import com.machining.aps.importer.HeaderMatcher.FieldMatch;
import com.machining.aps.importer.ImportType.FieldSpec;
import com.machining.aps.importer.ParsedImport.Cell;
import com.machining.aps.importer.ParsedImport.Row;
import com.machining.aps.importer.WorkbookSheetReader.SheetData;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 工作表装配阶段：识别表头 → 字段/列打分配对 → 逐行取值（含工艺工时横表展开）
 * → 类型转换与必填/业务校验 → 文件内重复键标记，最终产出 {@link ParsedImport.File}。
 *
 * <p>本类不碰文件 IO 与 POI，输入是已规整成 {@link SheetData} 的行数据。
 */
final class ImportRowAssembler {

    private ImportRowAssembler() {
    }

    static ParsedImport.File assemble(ImportType type, String fileKind,
                                      List<SheetData> sheets, MappingConfig mapping) {
        List<Row> allRows = new ArrayList<>();
        List<String> availableHeaders = new ArrayList<>();
        Map<String, String> fieldSources = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        HeaderMatcher matcher = new HeaderMatcher(type, mapping);
        for (SheetData sheet : sheets) {
            parseSheet(matcher, sheet, availableHeaders, fieldSources, warnings, allRows);
        }
        if (allRows.isEmpty()) {
            throw ImportErrors.badRequest("文件中没有可导入的数据行");
        }
        if (allRows.size() > SpreadsheetParser.MAX_DATA_ROWS) {
            throw ImportErrors.badRequest("展开后的数据行超过 " + SpreadsheetParser.MAX_DATA_ROWS + " 行，请拆分文件");
        }
        return build(type, fileKind, allRows, availableHeaders, fieldSources, warnings);
    }

    /** 原生厂家表格适配层产出的行也走同一套上限校验与文件内重复键标记。 */
    static ParsedImport.File build(ImportType type, String fileKind, List<Row> rows,
                                   List<String> availableHeaders, Map<String, String> fieldSources,
                                   List<String> warnings) {
        if (rows.isEmpty()) {
            throw ImportErrors.badRequest("文件中没有可导入的数据行");
        }
        if (rows.size() > SpreadsheetParser.MAX_DATA_ROWS) {
            throw ImportErrors.badRequest("展开后的数据行超过 " + SpreadsheetParser.MAX_DATA_ROWS + " 行，请拆分文件");
        }
        markDuplicates(type, rows);
        return new ParsedImport.File(fileKind, availableHeaders, fieldSources, warnings, rows);
    }

    /** 原生适配行已按字段名填好 normalized（值可以是字符串，复用同一套类型转换/必填/标准告警逻辑）。 */
    static void validateNativeRow(ImportType type, Row row) {
        Map<String, Integer> columns = new LinkedHashMap<>();
        int index = 0;
        for (String key : row.normalized.keySet()) {
            if (type.field(key) != null) {
                columns.put(key, index++);
            }
        }
        // 定额卡某些工序没有准备/单件工时：列在模型中存在但该桶为空，
        // 需要登记为“有列”，这样空值会按 0 分钟处理而不是报“缺少必填列”。
        if (type == ImportType.ROUTE_HOURS) {
            columns.putIfAbsent("setupMinutes", index++);
            columns.putIfAbsent("unitMinutes", index);
        }
        validateRow(type, row, columns, false, 1);
    }

    static Row nativeRow(ImportType type, String sheet, int rowNumber, Map<String, Object> raw) {
        return newRow(type, sheet, rowNumber, raw);
    }

    private static void parseSheet(HeaderMatcher matcher, SheetData sheet,
                                   List<String> availableHeaders, Map<String, String> fieldSources,
                                   List<String> globalWarnings, List<Row> output) {
        ImportType type = matcher.type();
        MappingConfig mapping = matcher.mapping();
        List<Map.Entry<Integer, List<Cell>>> entries = new ArrayList<>(sheet.rows().entrySet());
        int headerPosition = matcher.chooseHeaderPosition(entries);
        int headerStart = headerPosition;
        if (mapping.headerRows() > 0) {
            headerStart = Math.max(0, headerPosition - mapping.headerRows() + 1);
        } else {
            for (int back = 1; back <= 2 && headerPosition - back >= 0; back++) {
                List<Cell> previous = entries.get(headerPosition - back).getValue();
                if (ImportColumns.nonEmptyCount(previous) >= 2) {
                    headerStart = headerPosition - back;
                } else {
                    break;
                }
            }
        }
        int columns = Math.max(1, entries.subList(headerStart, entries.size()).stream()
                .mapToInt(entry -> entry.getValue().size()).max().orElse(1));
        if (columns > ImportLimits.MAX_COLUMNS) {
            throw ImportErrors.badRequest("工作表“" + sheet.name() + "”超过 " + ImportLimits.MAX_COLUMNS + " 列");
        }
        List<List<String>> headerParts = new ArrayList<>();
        List<String> headers = new ArrayList<>();
        for (int c = 0; c < columns; c++) {
            List<String> parts = new ArrayList<>();
            for (int p = headerStart; p <= headerPosition; p++) {
                String value = ImportColumns.textAt(entries.get(p).getValue(), c);
                if (value != null && !value.isBlank() && !parts.contains(value)) {
                    parts.add(value);
                }
            }
            headerParts.add(parts);
            String label = String.join(" / ", parts);
            headers.add(label.isBlank() ? "未命名列(" + ImportColumns.columnName(c) + ")" : label);
        }
        if (availableHeaders.isEmpty()) {
            availableHeaders.addAll(headers);
        }

        Map<Integer, FieldMatch> bestByColumn = new LinkedHashMap<>();
        Map<String, List<FieldMatch>> matchesByField = new LinkedHashMap<>();
        for (FieldSpec field : type.fields()) {
            List<FieldMatch> matches = new ArrayList<>();
            for (int c = 0; c < columns; c++) {
                int score = matcher.scoreField(field, c, headerParts.get(c));
                if (score > 0) {
                    matches.add(new FieldMatch(field.name(), c, score));
                }
            }
            matches.sort(Comparator.comparingInt(FieldMatch::score).reversed());
            matchesByField.put(field.name(), matches);
        }
        for (int c = 0; c < columns; c++) {
            FieldMatch best = null;
            for (List<FieldMatch> matches : matchesByField.values()) {
                for (FieldMatch match : matches) {
                    if (match.column() == c && (best == null || match.score() > best.score())) {
                        best = match;
                    }
                }
            }
            if (best != null) {
                bestByColumn.put(c, best);
            } else if (!headers.get(c).startsWith("未命名列")) {
                String warning = "未识别列“" + headers.get(c) + "”，其非空原值会保留在 rawJson";
                if (globalWarnings.size() < 60 && !globalWarnings.contains(warning)) {
                    globalWarnings.add(warning);
                }
            }
        }

        Map<String, Integer> primary = new LinkedHashMap<>();
        for (var entry : matchesByField.entrySet()) {
            List<FieldMatch> matches = entry.getValue().stream()
                    .filter(match -> bestByColumn.get(match.column()) != null
                            && bestByColumn.get(match.column()).field().equals(entry.getKey()))
                    .toList();
            if (!matches.isEmpty()) {
                FieldMatch selected = matches.getFirst();
                primary.put(entry.getKey(), selected.column());
                fieldSources.putIfAbsent(entry.getKey(), headers.get(selected.column()));
            }
        }

        List<Integer> operationColumns = matchesByField.getOrDefault("operationName", List.of()).stream()
                .filter(match -> bestByColumn.get(match.column()) != null
                        && bestByColumn.get(match.column()).field().equals("operationName"))
                .map(FieldMatch::column)
                .sorted()
                .toList();
        boolean horizontal = type == ImportType.ROUTE_HOURS && operationColumns.size() > 1;

        Map<Integer, String> rawKeys = uniqueRawKeys(headers);
        for (int dataPosition = headerPosition + 1; dataPosition < entries.size(); dataPosition++) {
            var entry = entries.get(dataPosition);
            List<Cell> values = entry.getValue();
            if (ImportColumns.nonEmptyCount(values) == 0) {
                continue;
            }
            Map<String, Object> raw = rawJson(values, rawKeys, headers);
            if (horizontal) {
                appendHorizontalRows(type, sheet.name(), entry.getKey() + 1, values, raw,
                        primary, matchesByField, bestByColumn, operationColumns, output);
            } else {
                Row row = newRow(type, sheet.name(), entry.getKey() + 1, raw);
                for (var selected : primary.entrySet()) {
                    putValue(row, selected.getKey(), values, selected.getValue());
                }
                validateRow(type, row, primary, false, 1);
                output.add(row);
            }
        }
    }

    private static Map<String, Object> rawJson(List<Cell> values, Map<Integer, String> keys,
                                               List<String> headers) {
        Map<String, Object> raw = new LinkedHashMap<>();
        for (int c = 0; c < values.size(); c++) {
            String value = ImportColumns.textAt(values, c);
            if (value == null || value.isBlank()) {
                continue;
            }
            raw.put(keys.getOrDefault(c, headers.get(c)), value);
        }
        return raw;
    }

    private static Map<Integer, String> uniqueRawKeys(List<String> headers) {
        Map<String, Integer> counts = new HashMap<>();
        for (String header : headers) {
            counts.merge(header, 1, Integer::sum);
        }
        Map<Integer, String> result = new LinkedHashMap<>();
        for (int c = 0; c < headers.size(); c++) {
            String header = headers.get(c);
            if (counts.getOrDefault(header, 0) > 1) {
                result.put(c, header + "@" + ImportColumns.columnName(c));
            } else {
                result.put(c, header);
            }
        }
        return result;
    }

    /** 工艺工时横表：一行里有多道工序列，按“就近归属”把设备/班组/工时列配到各工序，展开成多行。 */
    private static void appendHorizontalRows(ImportType type, String sheet, int rowNumber,
                                             List<Cell> values, Map<String, Object> raw,
                                             Map<String, Integer> primary,
                                             Map<String, List<FieldMatch>> matchesByField,
                                             Map<Integer, FieldMatch> bestByColumn,
                                             List<Integer> operationColumns, List<Row> output) {
        Map<Integer, Integer> blockByColumn = new HashMap<>();
        for (String field : List.of("equipmentCode", "operationGroup", "setupMinutes",
                "unitMinutes", "seqNo")) {
            List<FieldMatch> candidates = matchesByField.getOrDefault(field, List.of()).stream()
                    .filter(match -> bestByColumn.get(match.column()) != null
                            && bestByColumn.get(match.column()).field().equals(field))
                    .toList();
            for (FieldMatch candidate : candidates) {
                int nearest = nearestBlock(candidate.column(), operationColumns);
                blockByColumn.put(candidate.column(), nearest);
            }
        }
        boolean anyOperation = false;
        for (int i = 0; i < operationColumns.size(); i++) {
            String operationName = ImportColumns.textAt(values, operationColumns.get(i));
            if (operationName != null && !operationName.isBlank()) {
                anyOperation = true;
                break;
            }
        }
        if (!anyOperation) {
            Row row = newRow(type, sheet, rowNumber, raw);
            for (String commonField : List.of("routeCode", "lineCode", "productName")) {
                Integer c = primary.get(commonField);
                if (c != null) {
                    putValue(row, commonField, values, c);
                }
            }
            validateRow(type, row, primary, true, 1);
            output.add(row);
            return;
        }

        for (int i = 0; i < operationColumns.size(); i++) {
            Integer operationColumn = operationColumns.get(i);
            String operationName = ImportColumns.textAt(values, operationColumn);
            if (operationName == null || operationName.isBlank()) {
                continue;
            }
            Row row = newRow(type, sheet, rowNumber, raw);
            for (String commonField : List.of("routeCode", "lineCode", "productName")) {
                Integer c = primary.get(commonField);
                if (c != null) {
                    putValue(row, commonField, values, c);
                }
            }
            putValue(row, "operationName", values, operationColumn);
            for (var entry : blockByColumn.entrySet()) {
                if (entry.getValue() == i) {
                    String field = bestByColumn.get(entry.getKey()).field();
                    putValue(row, field, values, entry.getKey());
                }
            }
            if (!row.normalized.containsKey("seqNo")) {
                row.normalized.put("seqNo", i + 1);
            }
            validateRow(type, row, primary, true, i + 1);
            output.add(row);
        }
    }

    private static int nearestBlock(int column, List<Integer> blocks) {
        int best = 0;
        int distance = Integer.MAX_VALUE;
        for (int i = 0; i < blocks.size(); i++) {
            int current = Math.abs(blocks.get(i) - column);
            if (current < distance) {
                distance = current;
                best = i;
            }
        }
        return best;
    }

    private static Row newRow(ImportType type, String sheet, int rowNumber, Map<String, Object> raw) {
        Row row = new Row();
        row.sheetName = sheet;
        row.rowNumber = rowNumber;
        row.raw.putAll(raw);
        if (type == ImportType.EQUIPMENT || type == ImportType.PERSON || type == ImportType.ROUTE_HOURS) {
            row.action = "UPSERT";
        } else if (type == ImportType.HISTORY_PLAN) {
            row.action = "HISTORY_REF";
            row.normalized.put("marking", "HISTORY_ORDER_REFERENCE");
            row.warnings.add("历史计划仅保留在导入批次作为历史订单/WIP 参考，不创建正式订单，也不还原或创建排产版本、任务");
        } else {
            row.action = "CREATE";
            row.normalized.put("marking", "WIP_ORDER_REFERENCE");
        }
        return row;
    }

    private static void putValue(Row row, String field, List<Cell> values, int column) {
        String value = ImportColumns.textAt(values, column);
        if (value != null && !value.isBlank()) {
            row.normalized.put(field, value.trim());
        } else if ("equipmentCode".equals(field)) {
            // Keep an explicit blank distinct from an absent equipment column at commit time.
            row.normalized.put(field, "");
        }
    }

    private static void validateRow(ImportType type, Row row, Map<String, Integer> columns,
                                    boolean horizontal, int blockIndex) {
        for (FieldSpec field : type.fields()) {
            boolean required = field.required();
            if (type == ImportType.ROUTE_HOURS && field.name().equals("seqNo")) {
                required = !horizontal;
            }
            if (required && !row.normalized.containsKey(field.name())) {
                if (!columns.containsKey(field.name())) {
                    row.errors.add("缺少必填列：" + field.aliases().getFirst()
                            + "（请检查表头或 mappingJson）");
                } else {
                    row.errors.add("必填值为空：" + field.aliases().getFirst());
                }
            }
        }
        if (type == ImportType.ROUTE_HOURS && horizontal && !row.normalized.containsKey("seqNo")) {
            row.normalized.put("seqNo", blockIndex);
        }
        if (type == ImportType.ROUTE_HOURS) {
            for (String hoursField : List.of("setupMinutes", "unitMinutes")) {
                if (!columns.containsKey(hoursField)) {
                    row.errors.add("缺少必填列：" + RowValueParser.label(type, hoursField)
                            + "（请检查表头或 mappingJson）");
                }
            }
        }

        for (var entry : new ArrayList<>(row.normalized.entrySet())) {
            String field = entry.getKey();
            if (field.equals("marking")) {
                continue;
            }
            String value = String.valueOf(entry.getValue());
            try {
                switch (field) {
                    case "qty", "remainingQty", "completedQty", "seqNo" -> {
                        int number = RowValueParser.integer(value, field);
                        if (field.equals("qty") && number <= 0) {
                            throw new IllegalArgumentException("数量必须大于 0");
                        }
                        if (field.equals("seqNo") && number <= 0) {
                            throw new IllegalArgumentException("工序序号必须大于 0");
                        }
                        if (!field.equals("qty") && !field.equals("seqNo") && number < 0) {
                            throw new IllegalArgumentException("数量不能小于 0");
                        }
                        row.normalized.put(field, number);
                    }
                    case "setupMinutes", "unitMinutes" -> {
                        double number = Double.parseDouble(value);
                        if (!Double.isFinite(number) || number < 0 || number > 99_999_999.99d) {
                            throw new IllegalArgumentException("工时必须在 0 到 99999999.99 之间");
                        }
                        row.normalized.put(field, BigDecimal.valueOf(number)
                                .setScale(2, java.math.RoundingMode.HALF_UP).doubleValue());
                    }
                    case "dueAt", "readyAt", "plannedStartAt", "plannedEndAt" ->
                            row.normalized.put(field, RowValueParser.parseDateTime(value));
                    case "materialReady", "programReady" ->
                            row.normalized.put(field, RowValueParser.parseBoolean(value));
                    case "sizeCode" ->
                            row.normalized.put(field, RowValueParser.normalizeSize(value));
                    case "lineCodes", "equipmentCodes" ->
                            row.normalized.put(field, RowValueParser.splitCodes(value));
                    default -> {
                        int max = RowValueParser.maxLength(type, field);
                        if (value.length() > max) {
                            throw new IllegalArgumentException("长度不能超过 " + max + " 个字符");
                        }
                        row.normalized.put(field, value);
                    }
                }
            } catch (IllegalArgumentException exception) {
                row.normalized.remove(field);
                row.errors.add(RowValueParser.label(type, field) + "：" + exception.getMessage() + "（原值："
                        + Row.truncate(value, 80) + "）");
            }
        }

        if (row.normalized.get("remainingQty") instanceof Integer remaining
                && row.normalized.get("qty") instanceof Integer qty && remaining > qty) {
            row.errors.add("未完成数量不能大于订单数量");
        }
        if (row.normalized.get("completedQty") instanceof Integer completed
                && row.normalized.get("qty") instanceof Integer qty && completed > qty) {
            row.errors.add("已完成数量不能大于订单数量");
        }
        if (type == ImportType.ROUTE_HOURS) {
            for (String hoursField : List.of("setupMinutes", "unitMinutes")) {
                String fieldLabel = RowValueParser.label(type, hoursField);
                if (columns.containsKey(hoursField) && !row.normalized.containsKey(hoursField)
                        && row.errors.stream().noneMatch(error -> error.startsWith(fieldLabel + "："))) {
                    row.normalized.put(hoursField, 0.0d);
                    row.warnings.add(fieldLabel + "为空，按 0 分钟处理");
                }
            }
        }
        if (type == ImportType.EQUIPMENT && !row.normalized.containsKey("maxSize")) {
            row.warnings.add("未提供最大工件尺寸：新增设备按 small，已有设备保留原值；如不符请在设备页调整");
        }
        if (type == ImportType.WIP_ORDER
                && (row.normalized.containsKey("remainingQty")
                || row.normalized.containsKey("completedQty"))) {
            row.warnings.add("未完成/已完成数量仅保留在导入记录中；正式订单按总数量创建，工序进度从 0 开始，不会补造报工");
        }
        if (type == ImportType.HISTORY_PLAN
                && (row.normalized.containsKey("plannedStartAt")
                || row.normalized.containsKey("plannedEndAt"))) {
            row.warnings.add("历史计划开始/结束时间不会还原为排产任务");
        }
        if (row.normalized.containsKey("drawingNo")) {
            row.warnings.add("图号仅随导入暂存，不会自动作为产品名称或生产编号");
        }
        String key = switch (type) {
            case EQUIPMENT, PERSON -> RowValueParser.stringValue(row, "code");
            case WIP_ORDER, HISTORY_PLAN -> {
                String productionNo = RowValueParser.stringValue(row, "productionNo");
                yield productionNo == null ? "ROW-" + row.rowNumber : productionNo;
            }
            case ROUTE_HOURS -> {
                String route = RowValueParser.stringValue(row, "routeCode");
                Object seq = row.normalized.get("seqNo");
                yield route == null ? null : route + ":" + (seq == null ? "?" : seq);
            }
        };
        row.entityKey = Row.truncate(key, 128);
        if (!row.warnings.isEmpty()) {
            row.normalized.put("_warnings", List.copyOf(row.warnings));
        }
        row.errorMessage();
    }

    private static void markDuplicates(ImportType type, List<Row> rows) {
        if (type != ImportType.WIP_ORDER && type != ImportType.HISTORY_PLAN
                && type != ImportType.ROUTE_HOURS) {
            return;
        }
        Map<String, List<Row>> groups = new LinkedHashMap<>();
        for (Row row : rows) {
            String key = switch (type) {
                case WIP_ORDER, HISTORY_PLAN -> RowValueParser.stringValue(row, "productionNo");
                case ROUTE_HOURS -> row.entityKey;
                default -> null;
            };
            if (key != null && !key.isBlank() && !key.endsWith(":?")) {
                groups.computeIfAbsent(key.toUpperCase(Locale.ROOT), ignored -> new ArrayList<>()).add(row);
            }
        }
        for (var group : groups.values()) {
            if (group.size() > 1) {
                for (Row row : group) {
                    row.errors.add("文件内业务键重复：" + group.getFirst().entityKey
                            + "；请合并重复行或修正序号/生产编号");
                }
            }
        }
    }
}
