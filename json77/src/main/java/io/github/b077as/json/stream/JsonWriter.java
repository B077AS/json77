package io.github.b077as.json.stream;

import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.Limits;
import io.github.b077as.json.WriteOptions;

import java.io.Closeable;
import java.io.Flushable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Streaming JSON generator. It tracks its own structure, so it cannot produce malformed output: a
 * misplaced call throws instead. There is deliberately no way to inject raw text.
 *
 * <pre>{@code
 * out.beginObject().name("id").value(7).name("tags").beginArray().value("a").endArray().endObject();
 * }</pre>
 *
 * Instances are not thread safe.
 */
public final class JsonWriter implements Closeable, Flushable {

    private static final byte ROOT = 0;
    private static final byte ARRAY = 1;
    private static final byte OBJECT = 2;
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    /**
     * For each combination of htmlSafe, scriptSafe and asciiOnly: which ASCII characters may need an
     * escape. A marked character goes through the full rules in {@link #string}; an unmarked one is
     * copied as it is. The tables only let common text skip that work, they decide nothing.
     */
    private static final boolean[][] ASCII_CANDIDATES = new boolean[8][];

    static {
        for (int flags = 0; flags < 8; flags++) {
            boolean html = (flags & 1) != 0;
            boolean script = (flags & 2) != 0;
            boolean ascii = (flags & 4) != 0;
            boolean[] table = new boolean[0x80];
            for (int c = 0; c < 0x20; c++) {
                table[c] = true;
            }
            table['"'] = true;
            table['\\'] = true;
            table['<'] = html || script;
            table['>'] = html;
            table['&'] = html;
            table['\''] = html;
            table[0x7F] = ascii;
            ASCII_CANDIDATES[flags] = table;
        }
    }

    private final Appendable out;
    private final WriteOptions options;
    private final boolean pretty;
    private final boolean asciiOnly;
    private final boolean[] asciiCandidates;
    private byte[] kinds = new byte[32];
    private boolean[] filled = new boolean[32];
    private int depth;
    private boolean pendingName;

    private JsonWriter(Appendable out, WriteOptions options) {
        this.out = Objects.requireNonNull(out, "out");
        this.options = Objects.requireNonNull(options, "options");
        this.pretty = options.isPretty();
        this.asciiOnly = options.asciiOnly();
        this.asciiCandidates = ASCII_CANDIDATES[(options.htmlSafe() ? 1 : 0) | (options.scriptSafe() ? 2 : 0)
                | (options.asciiOnly() ? 4 : 0)];
    }

    public static JsonWriter of(Appendable out) {
        return new JsonWriter(out, WriteOptions.compact());
    }

    public static JsonWriter of(Appendable out, WriteOptions options) {
        return new JsonWriter(out, options);
    }

    public static String toString(JsonValue value, WriteOptions options) {
        StringBuilder out = new StringBuilder(256);
        new JsonWriter(out, options).value(value);
        return out.toString();
    }

    public WriteOptions options() {
        return options;
    }

    public JsonWriter beginObject() {
        return open(OBJECT, '{');
    }

    public JsonWriter beginArray() {
        return open(ARRAY, '[');
    }

    public JsonWriter endObject() {
        return close(OBJECT, '}');
    }

    public JsonWriter endArray() {
        return close(ARRAY, ']');
    }

    private JsonWriter open(byte kind, char bracket) {
        if (depth >= Limits.HARD_MAX_DEPTH) {
            throw new JsonException("output is nested deeper than " + Limits.HARD_MAX_DEPTH + " (is there a cycle?)");
        }
        beforeValue();
        append(bracket);
        depth++;
        if (depth == kinds.length) {
            kinds = Arrays.copyOf(kinds, depth * 2);
            filled = Arrays.copyOf(filled, depth * 2);
        }
        kinds[depth] = kind;
        filled[depth] = false;
        return this;
    }

    private JsonWriter close(byte kind, char bracket) {
        if (kinds[depth] != kind || pendingName) {
            throw new IllegalStateException("cannot write '" + bracket + "' here");
        }
        boolean hadContent = filled[depth];
        depth--;
        if (hadContent) {
            lineBreak();
        }
        append(bracket);
        return this;
    }

    public JsonWriter name(String name) {
        Objects.requireNonNull(name, "name");
        if (kinds[depth] != OBJECT || pendingName) {
            throw new IllegalStateException("a member name is not allowed here");
        }
        if (filled[depth]) {
            append(',');
        }
        filled[depth] = true;
        lineBreak();
        string(name);
        append(':');
        if (pretty) {
            append(' ');
        }
        pendingName = true;
        return this;
    }

    private void beforeValue() {
        switch (kinds[depth]) {
            case ROOT -> {
                if (filled[0]) {
                    throw new IllegalStateException("a document has one root value (use endLine for JSON Lines)");
                }
                filled[0] = true;
            }
            case ARRAY -> {
                if (filled[depth]) {
                    append(',');
                }
                filled[depth] = true;
                lineBreak();
            }
            default -> {
                if (!pendingName) {
                    throw new IllegalStateException("a member name is required first");
                }
                pendingName = false;
            }
        }
    }

    /** Ends one record of a JSON Lines stream, so that another root value may follow. */
    public JsonWriter endLine() {
        if (depth != 0 || !filled[0]) {
            throw new IllegalStateException("no complete value to end");
        }
        append('\n');
        filled[0] = false;
        return this;
    }

    public JsonWriter value(String value) {
        if (value == null) {
            return nullValue();
        }
        beforeValue();
        string(value);
        return this;
    }

    public JsonWriter value(boolean value) {
        return literal(value ? "true" : "false");
    }

    public JsonWriter value(long value) {
        return literal(Long.toString(value));
    }

    public JsonWriter value(double value) {
        return Double.isFinite(value) ? literal(Double.toString(value)) : nonFinite(Double.toString(value));
    }

    public JsonWriter value(float value) {
        return Float.isFinite(value) ? literal(Float.toString(value)) : nonFinite(Float.toString(value));
    }

    public JsonWriter value(BigDecimal value) {
        return value == null ? nullValue() : literal(value.toString());
    }

    public JsonWriter value(BigInteger value) {
        return value == null ? nullValue() : literal(value.toString());
    }

    public JsonWriter value(JsonNumber value) {
        if (value == null) {
            return nullValue();
        }
        return value.isFinite() ? literal(value.text()) : nonFinite(value.text());
    }

    private JsonWriter nonFinite(String text) {
        if (!options.allowNonFinite()) {
            throw new JsonException("NaN and Infinity cannot be written as JSON");
        }
        return literal(text);
    }

    public JsonWriter nullValue() {
        return literal("null");
    }

    private JsonWriter literal(String text) {
        beforeValue();
        append(text);
        return this;
    }

    public JsonWriter value(JsonValue value) {
        if (value == null) {
            return nullValue();
        }
        switch (value.kind()) {
            case STRING -> value(value.asString());
            case NUMBER -> value(value.asNumber());
            case BOOLEAN -> value(value.asBoolean());
            case NULL -> nullValue();
            case ARRAY -> {
                JsonArray array = value.asArray();
                if (!inline(array)) {
                    beginArray();
                    for (JsonValue item : array) {
                        value(item);
                    }
                    endArray();
                }
            }
            case OBJECT -> {
                JsonObject object = value.asObject();
                if (!inline(object)) {
                    beginObject();
                    for (Map.Entry<String, JsonValue> member : members(object)) {
                        name(member.getKey()).value(member.getValue());
                    }
                    endObject();
                }
            }
        }
        return this;
    }

    /** The members in order, or sorted by name if so configured. */
    private Iterable<Map.Entry<String, JsonValue>> members(JsonObject object) {
        if (!options.sortKeys()) {
            return object;
        }
        List<Map.Entry<String, JsonValue>> sorted = new ArrayList<>(object.size());
        for (Map.Entry<String, JsonValue> member : object) {
            sorted.add(member);
        }
        sorted.sort(Map.Entry.comparingByKey());
        return sorted;
    }

    /** Writes a small container on one line, if so configured and it fits. */
    private boolean inline(JsonValue container) {
        if (!options.isPretty() || options.inlineWidth() <= 0) {
            return false;
        }
        StringBuilder line = new StringBuilder();
        if (!renderInline(container, line, 0)) {
            return false;
        }
        beforeValue();
        append(line);
        return true;
    }

    private boolean renderInline(JsonValue value, StringBuilder line, int level) {
        // Every level adds at least one character, so this also bounds the recursion.
        if (level > options.inlineWidth() || line.length() > options.inlineWidth()) {
            return false;
        }
        if (value instanceof JsonArray array) {
            line.append('[');
            boolean first = true;
            for (JsonValue item : array) {
                if (!first) {
                    line.append(", ");
                }
                first = false;
                if (!renderInline(item, line, level + 1)) {
                    return false;
                }
            }
            line.append(']');
        } else if (value instanceof JsonObject object) {
            line.append('{');
            boolean first = true;
            for (Map.Entry<String, JsonValue> member : members(object)) {
                if (!first) {
                    line.append(", ");
                }
                first = false;
                String name = member.getKey();
                if (name.length() > options.inlineWidth()) {
                    return false;
                }
                new JsonWriter(line, options.withIndent("")).value(name);
                line.append(": ");
                if (!renderInline(member.getValue(), line, level + 1)) {
                    return false;
                }
            }
            line.append('}');
        } else {
            if (value.kind() == JsonValue.Kind.STRING && value.asString().length() > options.inlineWidth()) {
                return false;
            }
            new JsonWriter(line, options.withIndent("")).value(value);
        }
        return line.length() <= options.inlineWidth();
    }

    private void lineBreak() {
        if (pretty) {
            append(options.newline());
            for (int i = 0; i < depth; i++) {
                append(options.indent());
            }
        }
    }

    private void string(String s) {
        append('"');
        int length = s.length();
        int done = 0;
        for (int i = 0; i < length; i++) {
            char c = s.charAt(i);
            // Fast path for the characters that are always copied unchanged.
            if (c < 0x80 ? !asciiCandidates[c]
                    : !asciiOnly && c != 0x2028 && c != 0x2029 && !Character.isSurrogate(c)) {
                continue;
            }
            String replacement = null;
            boolean hex = false;
            if (c < 0x80) {
                switch (c) {
                    case '"' -> replacement = "\\\"";
                    case '\\' -> replacement = "\\\\";
                    case '\b' -> replacement = "\\b";
                    case '\f' -> replacement = "\\f";
                    case '\n' -> replacement = "\\n";
                    case '\r' -> replacement = "\\r";
                    case '\t' -> replacement = "\\t";
                    case '<' -> hex = options.htmlSafe()
                            || options.scriptSafe()
                            && i + 1 < length && (s.charAt(i + 1) == '/' || s.charAt(i + 1) == '!');
                    case '>', '&', '\'' -> hex = options.htmlSafe();
                    case 0x7F -> hex = options.asciiOnly();
                    default -> hex = c < 0x20;
                }
            } else if (Character.isHighSurrogate(c) && i + 1 < length && Character.isLowSurrogate(s.charAt(i + 1))) {
                if (options.asciiOnly()) {
                    append(s, done, i);
                    hexEscape(c);
                    hexEscape(s.charAt(i + 1));
                    done = i + 2;
                }
                i++;
                continue;
            } else if (Character.isSurrogate(c)) {
                // A lone surrogate is not valid Unicode: emit the replacement character.
                replacement = options.asciiOnly() ? "\\ufffd" : "�";
            } else {
                hex = options.asciiOnly() || c == 0x2028 || c == 0x2029;
            }
            if (replacement != null || hex) {
                append(s, done, i);
                if (hex) {
                    hexEscape(c);
                } else {
                    append(replacement);
                }
                done = i + 1;
            }
        }
        append(s, done, length);
        append('"');
    }

    private void hexEscape(char c) {
        append("\\u");
        append(HEX[c >> 12 & 0xF]);
        append(HEX[c >> 8 & 0xF]);
        append(HEX[c >> 4 & 0xF]);
        append(HEX[c & 0xF]);
    }

    private void append(char c) {
        try {
            out.append(c);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void append(CharSequence text) {
        try {
            out.append(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void append(CharSequence text, int from, int to) {
        if (from >= to) {
            return;
        }
        try {
            out.append(text, from, to);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void flush() {
        if (out instanceof Flushable flushable) {
            try {
                flushable.flush();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /** Closes the underlying target. Throws if the document was left unfinished. */
    @Override
    public void close() {
        if (depth != 0) {
            throw new JsonException("incomplete JSON document");
        }
        if (out instanceof Closeable closeable) {
            try {
                closeable.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
