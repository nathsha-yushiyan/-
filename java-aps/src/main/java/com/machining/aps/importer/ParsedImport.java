package com.machining.aps.importer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ParsedImport {
    private ParsedImport() {
    }

    record Cell(String text, Double number, boolean dateTime) {
        static Cell text(String value) {
            return new Cell(value, null, false);
        }
    }

    static final class Row {
        String sheetName;
        int rowNumber;
        final Map<String, Object> raw = new LinkedHashMap<>();
        final Map<String, Object> normalized = new LinkedHashMap<>();
        final List<String> errors = new ArrayList<>();
        final List<String> warnings = new ArrayList<>();
        String action = "CREATE";
        String entityKey;

        boolean valid() {
            return errors.isEmpty();
        }

        String errorMessage() {
            return errors.isEmpty() ? null : truncate(String.join("；", errors), 1000);
        }

        static String truncate(String value, int max) {
            if (value == null) {
                return null;
            }
            return value.length() <= max ? value : value.substring(0, max);
        }
    }

    record File(
            String fileKind,
            List<String> availableHeaders,
            Map<String, String> fieldSources,
            List<String> warnings,
            List<Row> rows
    ) {
    }
}
