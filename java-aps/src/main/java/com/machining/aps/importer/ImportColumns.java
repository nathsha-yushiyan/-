package com.machining.aps.importer;

import com.machining.aps.importer.ParsedImport.Cell;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;

/** 表头/列定位共用工具：Excel 列字母与下标互转、表头归一化、单元格安全取值。 */
final class ImportColumns {

    private ImportColumns() {
    }

    static int columnIndex(String letters) {
        int result = 0;
        for (int i = 0; i < letters.length(); i++) {
            result = result * 26 + letters.charAt(i) - 'A' + 1;
        }
        return result - 1;
    }

    static String columnName(int column) {
        int value = column + 1;
        StringBuilder result = new StringBuilder();
        while (value > 0) {
            int remainder = (value - 1) % 26;
            result.insert(0, (char) ('A' + remainder));
            value = (value - 1) / 26;
        }
        return result.toString();
    }

    /** NFKC 全半角归一化 + 小写 + 去掉非字母数字，让「工 序-名」能匹配「工序名」。 */
    static String normalizeHeader(String value) {
        if (value == null) {
            return "";
        }
        return Normalizer.normalize(value, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]", "");
    }

    static int nonEmptyCount(List<Cell> row) {
        int count = 0;
        for (Cell cell : row) {
            if (cell != null && cell.text() != null && !cell.text().isBlank()) {
                count++;
            }
        }
        return count;
    }

    static String textAt(List<Cell> row, int column) {
        if (column < 0 || column >= row.size()) {
            return null;
        }
        Cell cell = row.get(column);
        return cell == null ? null : cell.text();
    }

    static void ensureSize(List<Cell> row, int size) {
        while (row.size() < size) {
            row.add(null);
        }
    }
}
