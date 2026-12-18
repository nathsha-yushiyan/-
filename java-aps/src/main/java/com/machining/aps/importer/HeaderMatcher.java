package com.machining.aps.importer;

import com.machining.aps.importer.ImportType.FieldSpec;
import com.machining.aps.importer.ParsedImport.Cell;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 表头识别：为每个业务字段（productName、setupMinutes…）在表头各列打分。
 * 用户 mappingJson 显式指定的来源（表头文字 / A、B 列字母 / #1 列序号）优先级最高；
 * 否则按字段别名与归一化后的表头做“相等/包含”模糊匹配。
 */
final class HeaderMatcher {

    /** 列字母引用：A、$A、COL:A、COLUMN:A 均可（忽略大小写）。 */
    private static final Pattern COLUMN_REFERENCE =
            Pattern.compile("(?i)^(?:col(?:umn)?:)?\\$?([A-Z]{1,3})$");
    /** 数字列引用：#1 = 第 1 列（1 开始）。 */
    private static final Pattern NUMBER_REFERENCE = Pattern.compile("^#(\\d+)$");

    private final ImportType type;
    private final MappingConfig mapping;

    HeaderMatcher(ImportType type, MappingConfig mapping) {
        this.type = type;
        this.mapping = mapping;
    }

    record FieldMatch(String field, int column, int score) {
    }

    ImportType type() {
        return type;
    }

    MappingConfig mapping() {
        return mapping;
    }

    /**
     * 在前 20 个非空行里选表头位置：识别出的字段数权重最高（10000/个），
     * 去重字段数次之（5000/个），其次是列总分与非空单元格数。
     */
    int chooseHeaderPosition(List<Map.Entry<Integer, List<Cell>>> entries) {
        if (mapping.headerRow() != null) {
            int wanted = mapping.headerRow() - 1;
            for (int i = 0; i < entries.size(); i++) {
                if (entries.get(i).getKey() == wanted) {
                    return i;
                }
            }
            throw ImportErrors.badRequest("mappingJson.headerRow 指向的行不存在或为空");
        }
        int candidates = Math.min(20, entries.size());
        int bestPosition = 0;
        long bestScore = Long.MIN_VALUE;
        for (int i = 0; i < candidates; i++) {
            List<Cell> row = entries.get(i).getValue();
            Set<String> fields = new LinkedHashSet<>();
            int recognized = 0;
            long scores = 0;
            for (int c = 0; c < row.size(); c++) {
                FieldMatch best = null;
                for (FieldSpec field : type.fields()) {
                    int score = scoreField(field, c, Collections.singletonList(ImportColumns.textAt(row, c)));
                    if (score > 0 && (best == null || score > best.score())) {
                        best = new FieldMatch(field.name(), c, score);
                    }
                }
                if (best != null) {
                    recognized++;
                    fields.add(best.field());
                    scores += best.score();
                }
            }
            long score = recognized * 10_000L + fields.size() * 5_000L + scores
                    + Math.min(ImportColumns.nonEmptyCount(row), 100);
            if (score > bestScore) {
                bestScore = score;
                bestPosition = i;
            }
        }
        return bestPosition;
    }

    /** 某字段在某列（多行表头 parts）上的得分；0 = 不匹配。 */
    int scoreField(FieldSpec field, int column, List<String> parts) {
        List<String> custom = mapping.sources().get(field.name());
        if (custom != null && !custom.isEmpty()) {
            for (String source : custom) {
                if (sourceMatchesColumn(source, column, parts)) {
                    return 1_000_000 + field.aliases().size();
                }
            }
            return 0;
        }
        int best = 0;
        for (String part : parts) {
            String normalizedHeader = ImportColumns.normalizeHeader(part);
            if (normalizedHeader.isEmpty()) {
                continue;
            }
            for (String alias : field.aliases()) {
                String normalizedAlias = ImportColumns.normalizeHeader(alias);
                if (normalizedHeader.equals(normalizedAlias)) {
                    best = Math.max(best, 10_000 + normalizedAlias.length() * 10);
                } else if (normalizedHeader.contains(normalizedAlias)) {
                    best = Math.max(best, 1_000 + normalizedAlias.length() * 10
                            - Math.min(500, Math.max(0, normalizedHeader.length() - normalizedAlias.length())));
                }
            }
        }
        return best;
    }

    private boolean sourceMatchesColumn(String source, int column, List<String> parts) {
        String trimmed = source.trim();
        Matcher number = NUMBER_REFERENCE.matcher(trimmed);
        if (number.matches()) {
            return Integer.parseInt(number.group(1)) == column + 1;
        }
        Matcher reference = COLUMN_REFERENCE.matcher(trimmed);
        if (reference.matches()) {
            return ImportColumns.columnIndex(reference.group(1).toUpperCase()) == column;
        }
        String wanted = ImportColumns.normalizeHeader(trimmed);
        return parts.stream().map(ImportColumns::normalizeHeader).anyMatch(wanted::equals);
    }
}
