package com.machining.aps.importer;

import com.machining.aps.importer.ParsedImport.Cell;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row.MissingCellPolicy;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/**
 * 把 XLS/XLSX/CSV 原始文件读成统一的 {@link SheetData}（行号 → 单元格列表），
 * 只保留非空行、展开合并单元格；不做任何业务字段识别。
 *
 * <p>数字单元格同时保留数值与文本（整数去小数点、日期保留 ISO 时间），
 * CSV 先按 UTF-8 严格解码，失败再回退 GB18030（国内 Excel 常见导出编码）。
 */
final class WorkbookSheetReader {

    record SheetData(String name, TreeMap<Integer, List<Cell>> rows) {
    }

    private WorkbookSheetReader() {
    }

    static List<SheetData> read(byte[] bytes, String kind) throws IOException {
        return switch (kind) {
            case "XLS" -> readWorkbook(new HSSFWorkbook(new java.io.ByteArrayInputStream(bytes)));
            case "XLSX", "XLSM" -> readWorkbook(new XSSFWorkbook(new java.io.ByteArrayInputStream(bytes)));
            case "CSV" -> List.of(readCsv(bytes));
            default -> throw ImportErrors.badRequest("不支持的文件类型");
        };
    }

    private static List<SheetData> readWorkbook(Workbook workbook) throws IOException {
        try (workbook) {
            if (workbook.getNumberOfSheets() > ImportLimits.MAX_SHEETS) {
                throw ImportErrors.badRequest("工作表数量不能超过 " + ImportLimits.MAX_SHEETS);
            }
            List<SheetData> result = new ArrayList<>();
            int nonEmptyRows = 0;
            for (int sheetIndex = 0; sheetIndex < workbook.getNumberOfSheets(); sheetIndex++) {
                Sheet sheet = workbook.getSheetAt(sheetIndex);
                TreeMap<Integer, List<Cell>> rows = new TreeMap<>();
                for (org.apache.poi.ss.usermodel.Row row : sheet) {
                    List<Cell> cells = new ArrayList<>();
                    boolean nonBlank = false;
                    int lastNonBlank = -1;
                    for (int c = 0; c < row.getLastCellNum(); c++) {
                        org.apache.poi.ss.usermodel.Cell cell = row.getCell(c, MissingCellPolicy.RETURN_BLANK_AS_NULL);
                        Cell value = readCell(cell);
                        cells.add(value);
                        if (value != null && value.text() != null && !value.text().isBlank()) {
                            nonBlank = true;
                            lastNonBlank = c;
                        }
                    }
                    // 厂家原表常有上千列的纯样式空列（getLastCellNum 很大但没有内容），
                    // 按最后一个非空列截断；只有真实内容越界才拒绝。
                    if (lastNonBlank >= ImportLimits.MAX_COLUMNS) {
                        throw ImportErrors.badRequest("工作表“" + sheet.getSheetName()
                                + "”超过 " + ImportLimits.MAX_COLUMNS + " 列");
                    }
                    if (nonBlank) {
                        if (cells.size() > lastNonBlank + 1) {
                            cells.subList(lastNonBlank + 1, cells.size()).clear();
                        }
                        rows.put(row.getRowNum(), cells);
                        nonEmptyRows++;
                        if (nonEmptyRows > SpreadsheetParser.MAX_DATA_ROWS + 200) {
                            throw ImportErrors.badRequest("非空行过多，最多支持 "
                                    + SpreadsheetParser.MAX_DATA_ROWS + " 行数据");
                        }
                    }
                }
                fillMergedCells(sheet, rows);
                if (!rows.isEmpty()) {
                    result.add(new SheetData(sheet.getSheetName(), rows));
                }
            }
            return result;
        }
    }

    private static Cell readCell(org.apache.poi.ss.usermodel.Cell cell) {
        if (cell == null) {
            return null;
        }
        CellType type = cell.getCellType();
        if (type == CellType.FORMULA) {
            type = cell.getCachedFormulaResultType();
        }
        try {
            return switch (type) {
                case STRING -> Cell.text(cell.getStringCellValue());
                case NUMERIC -> numericCell(cell);
                case BOOLEAN -> Cell.text(Boolean.toString(cell.getBooleanCellValue()));
                case ERROR -> Cell.text("#CACHED_ERROR#");
                case BLANK, _NONE -> null;
                case FORMULA -> null;
            };
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static Cell numericCell(org.apache.poi.ss.usermodel.Cell cell) {
        double value = cell.getNumericCellValue();
        if (!Double.isFinite(value)) {
            return Cell.text("");
        }
        if (DateUtil.isCellDateFormatted(cell) && DateUtil.isValidExcelDate(value)) {
            try {
                LocalDateTime dateTime = DateUtil.getLocalDateTime(value);
                if (value == Math.rint(value)) {
                    dateTime = dateTime.toLocalDate().atTime(23, 59);
                }
                return new Cell(dateTime.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME), value, true);
            } catch (RuntimeException ignored) {
                // Fall through to the raw numeric value; date validation will reject it if necessary.
            }
        }
        String text;
        if (value == Math.rint(value) && Math.abs(value) < 1.0e15) {
            text = Long.toString((long) value);
        } else {
            text = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
        }
        return new Cell(text, value, false);
    }

    private static void fillMergedCells(Sheet sheet, TreeMap<Integer, List<Cell>> rows) {
        int maxContentColumn = rows.values().stream().mapToInt(List::size).max().orElse(0) - 1;
        for (var region : sheet.getMergedRegions()) {
            // 纯样式空列上的幽灵合并区域直接忽略（厂家原表常见）。
            if (region.getFirstColumn() > maxContentColumn) {
                continue;
            }
            if (region.getFirstColumn() >= ImportLimits.MAX_COLUMNS) {
                throw ImportErrors.badRequest("合并区域超过 " + ImportLimits.MAX_COLUMNS + " 列");
            }
            Cell topLeft = null;
            List<Cell> firstRow = rows.get(region.getFirstRow());
            if (firstRow != null && region.getFirstColumn() < firstRow.size()) {
                topLeft = firstRow.get(region.getFirstColumn());
            }
            for (List<Cell> row : rows.subMap(region.getFirstRow(), true,
                    region.getLastRow(), true).values()) {
                ImportColumns.ensureSize(row, region.getLastColumn() + 1);
                for (int c = region.getFirstColumn(); c <= region.getLastColumn(); c++) {
                    row.set(c, topLeft);
                }
            }
        }
    }

    private static SheetData readCsv(byte[] bytes) throws CharacterCodingException {
        String text;
        try {
            text = decode(bytes, StandardCharsets.UTF_8);
        } catch (CharacterCodingException exception) {
            text = decode(bytes, Charset.forName("GB18030"));
        }
        if (text.indexOf('\0') >= 0) {
            throw ImportErrors.badRequest("CSV 含有二进制 NUL 字符");
        }
        if (!text.isEmpty() && text.charAt(0) == '﻿') {
            text = text.substring(1);
        }
        char delimiter = detectDelimiter(text);
        List<List<String>> records = parseDelimited(text, delimiter);
        TreeMap<Integer, List<Cell>> rows = new TreeMap<>();
        int rowNumber = 0;
        for (List<String> record : records) {
            rowNumber++;
            List<Cell> cells = new ArrayList<>();
            boolean nonBlank = false;
            for (String value : record) {
                String trimmed = value == null ? null : value.trim();
                cells.add(trimmed == null || trimmed.isEmpty() ? null : Cell.text(trimmed));
                if (trimmed != null && !trimmed.isEmpty()) {
                    nonBlank = true;
                }
            }
            if (nonBlank) {
                rows.put(rowNumber - 1, cells);
            }
        }
        return new SheetData("CSV", rows);
    }

    private static String decode(byte[] bytes, Charset charset) throws CharacterCodingException {
        return charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString();
    }

    private static char detectDelimiter(String text) {
        int commas = 0;
        int tabs = 0;
        int semicolons = 0;
        String[] lines = text.split("\\r\\n|\\r|\\n", 21);
        for (int i = 0; i < lines.length && i < 20; i++) {
            commas += countChar(lines[i], ',');
            tabs += countChar(lines[i], '\t');
            semicolons += countChar(lines[i], ';');
        }
        if (tabs > commas && tabs >= semicolons) {
            return '\t';
        }
        if (semicolons > commas) {
            return ';';
        }
        return ',';
    }

    private static int countChar(String text, char wanted) {
        int count = 0;
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && c == wanted) {
                count++;
            }
        }
        return count;
    }

    private static List<List<String>> parseDelimited(String text, char delimiter) {
        List<List<String>> records = new ArrayList<>();
        List<String> record = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        boolean quoted = false;
        boolean afterQuote = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        value.append('"');
                        i++;
                    } else {
                        quoted = false;
                        afterQuote = true;
                    }
                } else {
                    value.append(c);
                }
                continue;
            }
            if (afterQuote && c != delimiter && c != '\r' && c != '\n') {
                throw ImportErrors.badRequest("CSV 引号结束后存在多余字符");
            }
            if (c == '"' && value.isEmpty()) {
                quoted = true;
                afterQuote = false;
            } else if (c == delimiter) {
                record.add(value.toString());
                value.setLength(0);
                afterQuote = false;
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                record.add(value.toString());
                records.add(record);
                record = new ArrayList<>();
                value.setLength(0);
                afterQuote = false;
            } else {
                value.append(c);
                afterQuote = false;
            }
        }
        if (quoted) {
            throw ImportErrors.badRequest("CSV 存在未闭合的引号");
        }
        if (!value.isEmpty() || !record.isEmpty()) {
            record.add(value.toString());
            records.add(record);
        }
        return records;
    }
}
