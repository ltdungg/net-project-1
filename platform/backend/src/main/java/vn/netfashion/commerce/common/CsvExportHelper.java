package vn.netfashion.commerce.common;

import java.nio.charset.StandardCharsets;
import java.util.List;

public final class CsvExportHelper {
    public static final int MAX_EXPORT_ROWS = 10_000;

    private CsvExportHelper() {}

    public static String cell(Object raw) {
        String text = raw == null ? "" : String.valueOf(raw);
        if (!text.isEmpty()) {
            char first = text.charAt(0);
            if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
                text = "'" + text;
            }
        }
        return '"' + text.replace("\"", "\"\"") + '"';
    }

    public static byte[] buildCsv(List<String> headers, List<List<Object>> rows) {
        StringBuilder out = new StringBuilder("\uFEFF");
        appendRow(out, headers.stream().map(h -> (Object) h).toList());
        for (List<Object> row : rows) {
            appendRow(out, row);
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendRow(StringBuilder out, List<Object> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) out.append(',');
            out.append(cell(cells.get(i)));
        }
        out.append("\r\n");
    }
}
