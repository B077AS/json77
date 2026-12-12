package io.github.b077as.json;

import io.github.b077as.json.query.JsonPointer;
import io.github.b077as.json.stream.JsonWriter;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Locale;
import java.util.Optional;

/**
 * A node of a JSON document: object, array, string, number, boolean or null.
 *
 * <p>The typed accessors never convert silently: asking a string for an int, or {@code 1.5} for a
 * long, throws instead of guessing.
 */
public sealed interface JsonValue permits JsonObject, JsonArray, JsonString, JsonNumber, JsonBool, JsonNull {

    enum Kind { OBJECT, ARRAY, STRING, NUMBER, BOOLEAN, NULL }

    Kind kind();

    static JsonValue of(String value) {
        return value == null ? JsonNull.INSTANCE : new JsonString(value);
    }

    static JsonValue of(boolean value) {
        return JsonBool.of(value);
    }

    static JsonValue of(long value) {
        return JsonNumber.of(value);
    }

    static JsonValue of(double value) {
        return JsonNumber.of(value);
    }

    static JsonValue of(BigDecimal value) {
        return value == null ? JsonNull.INSTANCE : JsonNumber.of(value);
    }

    static JsonValue of(BigInteger value) {
        return value == null ? JsonNull.INSTANCE : JsonNumber.of(value);
    }

    static JsonValue ofNull() {
        return JsonNull.INSTANCE;
    }

    default boolean isNull() {
        return this instanceof JsonNull;
    }

    default JsonObject asObject() {
        throw new JsonException(expected("object"));
    }

    default JsonArray asArray() {
        throw new JsonException(expected("array"));
    }

    default String asString() {
        throw new JsonException(expected("string"));
    }

    default boolean asBoolean() {
        throw new JsonException(expected("boolean"));
    }

    default JsonNumber asNumber() {
        throw new JsonException(expected("number"));
    }

    default int asInt() {
        return asNumber().intValue();
    }

    default long asLong() {
        return asNumber().longValue();
    }

    default double asDouble() {
        return asNumber().doubleValue();
    }

    default BigDecimal asBigDecimal() {
        return asNumber().bigDecimalValue();
    }

    default BigInteger asBigInteger() {
        return asNumber().bigIntegerValue();
    }

    private String expected(String wanted) {
        return "expected " + wanted + " but found " + kind().name().toLowerCase(Locale.ROOT);
    }

    /** Binds this tree with default settings: {@code payload.as(ChatMessage.class)}. */
    default <T> T as(Class<T> type) {
        return Json.mapper().convert(this, type);
    }

    default <T> T as(TypeRef<T> type) {
        return Json.mapper().convert(this, type);
    }

    /** Follows an RFC 6901 JSON Pointer such as {@code /users/0/name}. */
    default Optional<JsonValue> at(String pointer) {
        return JsonPointer.parse(pointer).find(this);
    }

    /** An independent copy; scalars are immutable and are returned as they are. */
    default JsonValue deepCopy() {
        return this;
    }

    default String toJson(WriteOptions options) {
        return JsonWriter.toString(this, options);
    }

    default String toPrettyString() {
        return toJson(WriteOptions.pretty());
    }
}
