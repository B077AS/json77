package io.github.b077as.json.tools;

import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonLimitException;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.Limits;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** RFC 4180 CSV to and from an array of flat objects. */
public final class CsvJson {

    private CsvJson() {
    }

    /**
     * Columns are the union of all member names, in first-seen order. Text that a spreadsheet would
     * run as a formula is prefixed with an apostrophe (CSV injection).
     */
    public static String toCsv(JsonValue rows) {
        JsonArray array = rows.asArray();
        Set<String> columns = new LinkedHashSet<>();
        for (JsonValue row : array) {
            columns.addAll(row.asObject().names());
        }
        StringBuilder out = new StringBuilder();
        List<String> line = new ArrayList<>(columns.size());
        for (String column : columns) {
            line.add(cell(JsonValue.of(column)));
        }
        out.append(String.join(",", line)).append("\r\n");
        for (JsonValue row : array) {
            line.clear();
            for (String column : columns) {
                line.add(cell(row.asObject().opt(column).orElse(JsonValue.ofNull())));
            }
            out.append(String.join(",", line)).append("\r\n");
        }
        return out.toString();
    }

    private static String cell(JsonValue value) {
        String text = switch (value.kind()) {
            case NULL -> "";
            case STRING -> neutralize(value.asString());
            default -> value.toString();
        };
        boolean quote = text.indexOf(',') >= 0 || text.indexOf('"') >= 0 || text.indexOf('\n') >= 0
                || text.indexOf('\r') >= 0;
        return quote ? '"' + text.replace("\"", "\"\"") + '"' : text;
    }

    private static String neutralize(String text) {
        if (!text.isEmpty() && "=+-@\t\r".indexOf(text.charAt(0)) >= 0) {
            return "'" + text;
        }
        return text;
    }

    /** The first row names the members. Every value is a string; nothing is guessed. */
    public static JsonArray fromCsv(String csv) {
        return fromCsv(csv, Limits.defaults());
    }

    public static JsonArray fromCsv(String csv, Limits limits) {
        if (csv.length() > limits.maxDocumentLength()) {
            throw new JsonLimitException("CSV is longer than " + limits.maxDocumentLength() + " characters");
        }
        List<List<String>> rows = parse(csv, limits);
        JsonArray result = new JsonArray();
        if (rows.isEmpty()) {
            return result;
        }
        List<String> header = rows.get(0);
        if (new LinkedHashSet<>(header).size() != header.size()) {
            throw new JsonException("CSV has two columns with the same name");
        }
        for (int i = 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row.size() != header.size()) {
                throw new JsonException("CSV row " + (i + 1) + " has " + row.size() + " cells, expected "
                        + header.size());
            }
            JsonObject object = new JsonObject();
            for (int c = 0; c < header.size(); c++) {
                object.put(header.get(c), row.get(c));
            }
            result.add(object);
        }
        return result;
    }

    private static List<List<String>> parse(String csv, Limits limits) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        boolean closed = false;
        long cells = 0;
        int length = csv.length();
        for (int i = csv.startsWith("﻿") ? 1 : 0; i < length; i++) {
            char c = csv.charAt(i);
            if (quoted) {
                if (c != '"') {
                    cell.append(c);
                } else if (i + 1 < length && csv.charAt(i + 1) == '"') {
                    cell.append('"');
                    i++;
                } else {
                    quoted = false;
                    closed = true;
                }
            } else if (c == ',' || c == '\n' || c == '\r') {
                if (++cells > limits.maxValues()) {
                    throw new JsonLimitException("CSV has more than " + limits.maxValues() + " cells");
                }
                row.add(cell.toString());
                cell.setLength(0);
                closed = false;
                if (c != ',') {
                    if (c == '\r' && i + 1 < length && csv.charAt(i + 1) == '\n') {
                        i++;
                    }
                    rows.add(row);
                    row = new ArrayList<>();
                }
            } else if (c == '"' && cell.length() == 0 && !closed) {
                quoted = true;
            } else if (closed || c == '"') {
                throw new JsonException("malformed CSV quoting in row " + (rows.size() + 1));
            } else {
                cell.append(c);
            }
        }
        if (quoted) {
            throw new JsonException("CSV ends inside a quoted cell");
        }
        if (cell.length() > 0 || closed || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }
}
