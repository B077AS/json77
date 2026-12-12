package io.github.b077as.json;

import java.io.InputStream;
import java.util.List;

/**
 * json77 with default settings: strict, safe, no setup.
 *
 * <pre>{@code
 * JsonObject user = Json.obj("name", "Ann", "age", 30, "tags", Json.arr("a", "b"));
 * String text = Json.write(user);
 * User back = Json.read(text, User.class);
 * }</pre>
 */
public final class Json {

    private static final Json77 DEFAULT = Json77.builder().build();

    private Json() {
    }

    /** The shared default mapper. */
    public static Json77 mapper() {
        return DEFAULT;
    }

    public static Json77.Builder builder() {
        return Json77.builder();
    }

    /**
     * Names and values in turn, as many as you like: {@code Json.obj("name", "Ann", "age", 30)}.
     * A missing value, a name that is not a string or a repeated name throws
     * {@link IllegalArgumentException}.
     */
    public static JsonObject obj(Object... namesAndValues) {
        return JsonObject.of(namesAndValues);
    }

    public static JsonArray arr(Object... values) {
        return JsonArray.of(values);
    }

    /**
     * {@code Json.template("{id: ?, tags: [?, 'x']}", id, tag)}. See {@link Json77#template}.
     */
    public static JsonValue template(String template, Object... arguments) {
        return DEFAULT.template(template, arguments);
    }

    // ------------------------------------------------------------------ parse, read, write

    public static JsonValue parse(String json) {
        return DEFAULT.parse(json);
    }

    public static JsonValue parse(byte[] utf8) {
        return DEFAULT.parse(utf8);
    }

    public static JsonValue parse(InputStream utf8) {
        return DEFAULT.parse(utf8);
    }

    public static List<JsonValue> parseLines(String text) {
        return DEFAULT.parseLines(text);
    }

    public static <T> T read(String json, Class<T> type) {
        return DEFAULT.read(json, type);
    }

    public static <T> T read(String json, TypeRef<T> type) {
        return DEFAULT.read(json, type);
    }

    public static <T> T read(byte[] utf8, Class<T> type) {
        return DEFAULT.read(utf8, type);
    }

    public static <T> T read(InputStream utf8, Class<T> type) {
        return DEFAULT.read(utf8, type);
    }

    public static <T> T convert(Object value, Class<T> type) {
        return DEFAULT.convert(value, type);
    }

    public static <T> T convert(Object value, TypeRef<T> type) {
        return DEFAULT.convert(value, type);
    }

    public static JsonValue toTree(Object value) {
        return DEFAULT.toTree(value);
    }

    public static String write(Object value) {
        return DEFAULT.write(value);
    }

    public static String writePretty(Object value) {
        return DEFAULT.writePretty(value);
    }

    public static byte[] writeBytes(Object value) {
        return DEFAULT.writeBytes(value);
    }

    /** RFC 8785 canonical form, for hashing and signing. */
    public static String canonical(Object value) {
        return DEFAULT.canonical(value);
    }
}
