package io.github.b077as.json;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** A mutable JSON object that keeps insertion order. */
public final class JsonObject implements JsonValue, Iterable<Map.Entry<String, JsonValue>> {

    private final LinkedHashMap<String, JsonValue> members;

    public JsonObject() {
        members = new LinkedHashMap<>();
    }

    private JsonObject(LinkedHashMap<String, JsonValue> members) {
        this.members = members;
    }

    /** {@code JsonObject.of("name", "Ann", "age", 30)}. */
    public static JsonObject of(Object... namesAndValues) {
        if (namesAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("expected name/value pairs, but got " + namesAndValues.length
                    + " arguments: a name or a value is missing");
        }
        JsonObject object = new JsonObject();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            if (!(namesAndValues[i] instanceof String name)) {
                throw new IllegalArgumentException("argument " + (i + 1) + " should be a member name (a String)");
            }
            if (object.has(name)) {
                throw new IllegalArgumentException("argument " + (i + 1) + " repeats an earlier member name");
            }
            object.put(name, wrap(namesAndValues[i + 1]));
        }
        return object;
    }

    static JsonValue wrap(Object value) {
        if (value == null) {
            return JsonNull.INSTANCE;
        }
        if (value instanceof JsonValue json) {
            return json;
        }
        if (value instanceof CharSequence || value instanceof Character) {
            return new JsonString(value.toString());
        }
        if (value instanceof Boolean flag) {
            return JsonBool.of(flag);
        }
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            return JsonNumber.of(((Number) value).longValue());
        }
        if (value instanceof Double d) {
            return JsonNumber.of(d.doubleValue());
        }
        if (value instanceof Float f) {
            return JsonNumber.of(f.floatValue());
        }
        if (value instanceof BigDecimal d) {
            return JsonNumber.of(d);
        }
        if (value instanceof BigInteger i) {
            return JsonNumber.of(i);
        }
        // Lists, maps, records, dates, your own classes: whatever the default mapper can write.
        return Json.toTree(value);
    }

    /** Adds any Java value, including null. Chainable: {@code obj.with("a", 1).with("b", list)}. */
    public JsonObject with(String name, Object value) {
        return put(name, wrap(value));
    }

    @Override
    public Kind kind() {
        return Kind.OBJECT;
    }

    @Override
    public JsonObject asObject() {
        return this;
    }

    public int size() {
        return members.size();
    }

    public boolean isEmpty() {
        return members.isEmpty();
    }

    public boolean has(String name) {
        return members.containsKey(name);
    }

    public Set<String> names() {
        return Collections.unmodifiableSet(members.keySet());
    }

    /** The member, which must exist. */
    public JsonValue get(String name) {
        JsonValue value = members.get(name);
        if (value == null) {
            throw new JsonException("missing member '" + name + "'");
        }
        return value;
    }

    /** The member, if present (an explicit {@code null} is present). */
    public Optional<JsonValue> opt(String name) {
        return Optional.ofNullable(members.get(name));
    }

    public String getString(String name) {
        return get(name).asString();
    }

    public int getInt(String name) {
        return get(name).asInt();
    }

    public long getLong(String name) {
        return get(name).asLong();
    }

    public double getDouble(String name) {
        return get(name).asDouble();
    }

    public BigDecimal getBigDecimal(String name) {
        return get(name).asBigDecimal();
    }

    public boolean getBoolean(String name) {
        return get(name).asBoolean();
    }

    public JsonObject getObject(String name) {
        return get(name).asObject();
    }

    public JsonArray getArray(String name) {
        return get(name).asArray();
    }

    /** The fallback is used when the member is absent or null; a wrong type still throws. */
    public String getString(String name, String fallback) {
        JsonValue value = members.get(name);
        return value == null || value.isNull() ? fallback : value.asString();
    }

    public int getInt(String name, int fallback) {
        JsonValue value = members.get(name);
        return value == null || value.isNull() ? fallback : value.asInt();
    }

    public long getLong(String name, long fallback) {
        JsonValue value = members.get(name);
        return value == null || value.isNull() ? fallback : value.asLong();
    }

    public double getDouble(String name, double fallback) {
        JsonValue value = members.get(name);
        return value == null || value.isNull() ? fallback : value.asDouble();
    }

    public boolean getBoolean(String name, boolean fallback) {
        JsonValue value = members.get(name);
        return value == null || value.isNull() ? fallback : value.asBoolean();
    }

    // ------------------------------------------------------------------ forgiving reads
    // For JSON from elsewhere: a missing member or an unexpected type gives a default, never an
    // exception. The get... methods above are strict.

    /** The text of a string, number or boolean; the JSON of an object or array. */
    public String optString(String name, String fallback) {
        JsonValue value = members.get(name);
        if (value == null || value.isNull()) {
            return fallback;
        }
        return value.kind() == Kind.STRING ? value.asString() : value.toString();
    }

    public String optString(String name) {
        return optString(name, "");
    }

    /** A number, or a string holding one, without loss; otherwise the fallback. */
    private BigDecimal optNumber(String name) {
        JsonValue value = members.get(name);
        if (value instanceof JsonNumber number && number.isFinite()) {
            return number.bigDecimalValue();
        }
        if (value instanceof JsonString string && string.value().length() <= 100
                && JsonNumber.isJsonNumber(string.value())) {
            try {
                return JsonNumber.parse(string.value()).bigDecimalValue();
            } catch (JsonException outOfRange) {
                return null;
            }
        }
        return null;
    }

    public long optLong(String name, long fallback) {
        BigDecimal number = optNumber(name);
        if (number != null) {
            try {
                return number.longValueExact();
            } catch (ArithmeticException inexact) {
                return fallback;
            }
        }
        return fallback;
    }

    public int optInt(String name, int fallback) {
        long value = optLong(name, fallback);
        return value < Integer.MIN_VALUE || value > Integer.MAX_VALUE ? fallback : (int) value;
    }

    public double optDouble(String name, double fallback) {
        BigDecimal number = optNumber(name);
        double value = number == null ? Double.NaN : number.doubleValue();
        return Double.isFinite(value) ? value : fallback;
    }

    /** A boolean, or the strings {@code "true"} and {@code "false"} in any case. */
    public boolean optBoolean(String name, boolean fallback) {
        JsonValue value = members.get(name);
        if (value instanceof JsonBool flag) {
            return flag.asBoolean();
        }
        if (value instanceof JsonString string) {
            if (string.value().equalsIgnoreCase("true")) {
                return true;
            }
            if (string.value().equalsIgnoreCase("false")) {
                return false;
            }
        }
        return fallback;
    }

    /** The object, or a new empty one (not attached to this) so that calls can be chained. */
    public JsonObject optObject(String name) {
        return members.get(name) instanceof JsonObject object ? object : new JsonObject();
    }

    /** The array, or a new empty one (not attached to this). */
    public JsonArray optArray(String name) {
        return members.get(name) instanceof JsonArray array ? array : new JsonArray();
    }

    public JsonObject put(String name, JsonValue value) {
        if (name == null) {
            throw new IllegalArgumentException("member name must not be null");
        }
        if (value == this) {
            throw new JsonException("an object cannot contain itself");
        }
        members.put(name, value == null ? JsonNull.INSTANCE : value);
        return this;
    }

    public JsonObject put(String name, String value) {
        return put(name, JsonValue.of(value));
    }

    public JsonObject put(String name, long value) {
        return put(name, JsonValue.of(value));
    }

    public JsonObject put(String name, double value) {
        return put(name, JsonValue.of(value));
    }

    public JsonObject put(String name, boolean value) {
        return put(name, JsonValue.of(value));
    }

    public JsonObject put(String name, BigDecimal value) {
        return put(name, JsonValue.of(value));
    }

    public JsonObject putNull(String name) {
        return put(name, JsonNull.INSTANCE);
    }

    public JsonValue remove(String name) {
        return members.remove(name);
    }

    public Map<String, JsonValue> asMap() {
        return Collections.unmodifiableMap(members);
    }

    @Override
    public Iterator<Map.Entry<String, JsonValue>> iterator() {
        return members.entrySet().iterator();
    }

    @Override
    public JsonObject deepCopy() {
        LinkedHashMap<String, JsonValue> copy = new LinkedHashMap<>(Math.max(16, members.size() * 2));
        members.forEach((name, value) -> copy.put(name, value.deepCopy()));
        return new JsonObject(copy);
    }

    /** Member order does not matter. */
    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof JsonObject object && members.equals(object.members);
    }

    @Override
    public int hashCode() {
        return members.hashCode();
    }

    @Override
    public String toString() {
        return toJson(WriteOptions.compact());
    }
}
