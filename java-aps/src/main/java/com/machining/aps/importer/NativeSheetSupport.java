package com.machining.aps.importer;

import com.machining.aps.importer.ParsedImport.Cell;
import com.machining.aps.importer.WorkbookSheetReader.SheetData;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** 原生表格适配器共用的取数/表头工具。 */
final class NativeSheetSupport {

    private NativeSheetSupport() {
    }

    static String clean(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** 去掉所有空白（含换行），用于“车 铣 恒 温 车 间”“技\n术”这类排版。 */
    static String squeeze(String value) {
        return value == null ? null : value.replaceAll("\\s+", "");
    }

    static String cell(SheetData sheet, int rowIndex, int column) {
        List<Cell> row = sheet.rows().get(rowIndex);
        return row == null ? null : ImportColumns.textAt(row, column);
    }

    /** 在前 scanRows 行里找第一个包含全部关键字的行号（0-based），找不到返回 -1。 */
    static int findHeaderRow(SheetData sheet, int scanRows, String... keywords) {
        int limit = Math.min(scanRows, sheet.rows().size());
        List<Map.Entry<Integer, List<Cell>>> entries = new ArrayList<>(sheet.rows().entrySet());
        for (int i = 0; i < limit; i++) {
            List<Cell> row = entries.get(i).getValue();
            boolean allFound = true;
            for (String keyword : keywords) {
                boolean found = false;
                for (Cell cell : row) {
                    if (cell != null && cell.text() != null && cell.text().contains(keyword)) {
                        found = true;
                        break;
                    }
                }
                if (!found) {
                    allFound = false;
                    break;
                }
            }
            if (allFound) {
                return entries.get(i).getKey();
            }
        }
        return -1;
    }

    /** 多行表头：把 fromRow..toRow 每列非空文字按顺序拼起来，便于按关键字定位列。 */
    static List<String> joinHeaders(SheetData sheet, int fromRow, int toRow) {
        List<Map.Entry<Integer, List<Cell>>> entries = new ArrayList<>(sheet.rows().entrySet());
        int columns = 0;
        for (int i = 0; i < entries.size(); i++) {
            int rowIndex = entries.get(i).getKey();
            if (rowIndex >= fromRow && rowIndex <= toRow) {
                columns = Math.max(columns, entries.get(i).getValue().size());
            }
        }
        List<String> joined = new ArrayList<>();
        for (int c = 0; c < columns; c++) {
            List<String> parts = new ArrayList<>();
            for (var entry : entries) {
                int rowIndex = entry.getKey();
                if (rowIndex < fromRow || rowIndex > toRow) {
                    continue;
                }
                String text = ImportColumns.textAt(entry.getValue(), c);
                if (text != null && !text.isBlank() && !parts.contains(text.trim())) {
                    parts.add(text.trim());
                }
            }
            joined.add(String.join("/", parts));
        }
        return joined;
    }

    /** 表头归一化：NFKC + 去空白标点，便于宽松匹配。 */
    static String norm(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", "");
    }

    /** 按候选关键字顺序在已拼接表头中找列（0-based）；表头包含全部 pieces 即命中。 */
    static int findColumn(List<String> joinedHeaders, String... pieces) {
        for (String header : joinedHeaders) {
            String normalizedHeader = norm(header);
            boolean all = true;
            for (String piece : pieces) {
                if (!normalizedHeader.contains(norm(piece))) {
                    all = false;
                    break;
                }
            }
            if (all) {
                return joinedHeaders.indexOf(header);
            }
        }
        return -1;
    }

    static List<Map.Entry<Integer, List<Cell>>> entries(SheetData sheet) {
        return new ArrayList<>(sheet.rows().entrySet());
    }

    static TreeMap<Integer, List<Cell>> rows(SheetData sheet) {
        return sheet.rows();
    }

    static int parseIntOrZero(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return new java.math.BigDecimal(value.trim()).intValue();
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    /** 脱敏：中文姓名保留姓氏（第一个字符），其余用 ** 代替。 */
    static String maskName(String name) {
        String cleaned = clean(name);
        if (cleaned == null) {
            return null;
        }
        if (cleaned.length() <= 1) {
            return cleaned + "**";
        }
        return cleaned.charAt(0) + "*".repeat(Math.max(2, cleaned.length() - 1));
    }

    /** 脱敏：质量编号/系列号保留前两位，其余掩码。 */
    static String maskSerial(String serial) {
        String cleaned = clean(serial);
        if (cleaned == null) {
            return null;
        }
        if (cleaned.length() <= 2) {
            return cleaned + "**";
        }
        return cleaned.substring(0, 2) + "****";
    }
}
