package com.machining.aps.kpi;

import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.List;
import java.util.Map;

/** UTF-8 CSV writing with formula-injection neutralization for text cells. */
@Component
public class KpiCsv {
    private static final String DANGEROUS_PREFIXES = "=+-@\t\r\n";

    public void writeHeader(Writer writer, List<KpiDtos.Column> columns) {
        try {
            writer.write('﻿');
            writeRow(writer, columns.stream().map(KpiDtos.Column::label).toList());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public void writeRows(Writer writer, List<KpiDtos.Column> columns,
                          List<Map<String, Object>> rows) {
        try {
            for (Map<String, Object> row : rows) {
                writeRow(writer, columns.stream().map(column -> row.get(column.key())).toList());
            }
            writer.flush();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public void flush(Writer writer) {
        try {
            writer.flush();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private void writeRow(Writer writer, List<?> values) throws IOException {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                writer.write(',');
            }
            writer.write(csvCell(values.get(i)));
        }
        writer.write("\r\n");
    }

    static String csvCell(Object value) {
        String text = value == null ? "" : value instanceof String textValue
                ? safeText(textValue) : String.valueOf(value);
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    /**
     * Only text is neutralized: real BigDecimal/Long negative values must stay
     * numeric. Leading whitespace before a formula trigger is also handled.
     */
    static String safeText(String text) {
        if (text.isEmpty()) {
            return text;
        }
        int first = 0;
        while (first < text.length() && Character.isWhitespace(text.charAt(first))) {
            first++;
        }
        boolean dangerous = first < text.length()
                && DANGEROUS_PREFIXES.indexOf(text.charAt(first)) >= 0;
        if (DANGEROUS_PREFIXES.indexOf(text.charAt(0)) >= 0) {
            dangerous = true;
        }
        return dangerous ? "'" + text : text;
    }
}
