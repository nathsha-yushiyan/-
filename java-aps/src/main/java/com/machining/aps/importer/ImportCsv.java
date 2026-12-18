package com.machining.aps.importer;

import java.util.List;

final class ImportCsv {
    private ImportCsv() {
    }

    static String create(List<List<?>> records) {
        StringBuilder result = new StringBuilder();
        for (List<?> record : records) {
            for (int i = 0; i < record.size(); i++) {
                if (i > 0) {
                    result.append(',');
                }
                result.append(escape(record.get(i)));
            }
            result.append("\r\n");
        }
        return result.toString();
    }

    private static String escape(Object value) {
        String text = value == null ? "" : String.valueOf(value);
        if (text.matches("^\\s*[=+\\-@].*")) {
            text = "'" + text;
        }
        if (text.contains(",") || text.contains("\"") || text.contains("\r") || text.contains("\n")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }
}
