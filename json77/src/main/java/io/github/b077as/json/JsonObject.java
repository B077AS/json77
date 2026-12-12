package io.github.b077as.json;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Arrays;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** A mutable JSON object that keeps insertion order. */
public final class JsonObject implements JsonValue, Iterable<Map.Entry<String, JsonValue>> {

    /**
     * Most objects are small. Up to this many members are kept in arrays and found by comparing
     * hashes, which costs far less than a map. A larger object moves into a {@link LinkedHashMap} for
     * good, so lookups and removals stay fast however many members there are, crafted collisions
     * included.
     */
    private static final int SMALL = 16;

    // The small form, in insertion order: names[i] has value values[i] and hash hashes[i].
    private String[] names;
    private JsonValue[] values;
    private int[] hashes;
    private int size;
    /** The large form; once set, the arrays are no longer used. */
    private LinkedHashMap<String, JsonValue> members;
    /** Counts additions and removals, so that iterators fail fast as those of a map do. */
    private int modCount;

    public JsonObject() {
    }

    /** Position of a member in the small form, or -1. */
    private int indexOf(String name) {
        if (name == null) {
            return -1;
        }
        int hash = name.hashCode();
        for (int i = 0; i < size; i++) {
            if (hashes[i] == hash && names[i].equals(name)) {
                return i;
            }
        }
        return -1;
    }

    /** The member, or null if absent (a JSON null is {@link JsonNull}). */
    private JsonValue find(String name) {
        if (members != null) {
            return members.get(name);
        }
        int i = indexOf(name);
        return i < 0 ? null : values[i];
    }

    /** Adds or replaces a member; a replaced member keeps its position. No checks. */
    private void store(String name, JsonValue value) {
        if (members != null) {
            members.put(name, value);
            return;
        }
        int i = indexOf(name);
        if (i >= 0) {
            values[i] = value;
            return;
        }
        if (size == SMALL) {
            LinkedHashMap<String, JsonValue> map = new LinkedHashMap<>(SMALL * 4);
            for (int j = 0; j < size; j++) {
                map.put(names[j], values[j]);
            }
            map.put(name, value);
            members = map;
            names = null;
            values = null;
            hashes = null;
            size = 0;
            modCount++;
            return;
        }
        if (names == null) {
            names = new String[8];
            values = new JsonValue[8];
            hashes = new int[8];
        } else if (size == names.length) {
            int capacity = Math.min(SMALL, size * 2);
            names = Arrays.copyOf(names, capacity);
            values = Arrays.copyOf(values, capacity);
            hashes = Arrays.copyOf(hashes, capacity);
        }
        names[size] = name;
        values[size] = value;
        hashes[size] = name.hashCode();
        size++;
        modCount++;
    }

    private JsonValue removeAt(int i) {
        JsonValue removed = values[i];
        int after = size - i - 1;
        System.arraycopy(names, i + 1, names, i, after);
        System.arraycopy(values, i + 1, values, i, after);
        System.arraycopy(hashes, i + 1, hashes, i, after);
        size--;
        names[size] = null;
        values[size] = null;
        modCount++;
        return removed;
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
        return members != null ? members.size() : size;
    }

    public boolean isEmpty() {
        return size() == 0;
    }

    public boolean has(String name) {
        return members != null ? members.containsKey(name) : indexOf(name) >= 0;
    }

    /** The member names in order: a read-only view that follows later changes. */
    public Set<String> names() {
        return Collections.unmodifiableSet(new View().keySet());
    }

    /** The member, which must exist. */
    public JsonValue get(String name) {
        JsonValue value = find(name);
        if (value == null) {
            throw new JsonException("missing member '" + name + "'");
        }
        return value;
    }

    /** The member, if present (an explicit {@code null} is present). */
    public Optional<JsonValue> opt(String name) {
        return Optional.ofNullable(find(name));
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
        JsonValue value = find(name);
        return value == null || value.isNull() ? fallback : value.asString();
    }

    public int getInt(String name, int fallback) {
        JsonValue value = find(name);
        return value == null || value.isNull() ? fallback : value.asInt();
    }

    public long getLong(String name, long fallback) {
        JsonValue value = find(name);
        return value == null || value.isNull() ? fallback : value.asLong();
    }

    public double getDouble(String name, double fallback) {
        JsonValue value = find(name);
        return value == null || value.isNull() ? fallback : value.asDouble();
    }

    public boolean getBoolean(String name, boolean fallback) {
        JsonValue value = find(name);
        return value == null || value.isNull() ? fallback : value.asBoolean();
    }

    // ------------------------------------------------------------------ forgiving reads
    // For JSON from elsewhere: a missing member or an unexpected type gives a default, never an
    // exception. The get... methods above are strict.

    /** The text of a string, number or boolean; the JSON of an object or array. */
    public String optString(String name, String fallback) {
        JsonValue value = find(name);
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
        JsonValue value = find(name);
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
        JsonValue value = find(name);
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
        return find(name) instanceof JsonObject object ? object : new JsonObject();
    }

    /** The array, or a new empty one (not attached to this). */
    public JsonArray optArray(String name) {
        return find(name) instanceof JsonArray array ? array : new JsonArray();
    }

    public JsonObject put(String name, JsonValue value) {
        if (name == null) {
            throw new IllegalArgumentException("member name must not be null");
        }
        if (value == this) {
            throw new JsonException("an object cannot contain itself");
        }
        store(name, value == null ? JsonNull.INSTANCE : value);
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
        if (members != null) {
            return members.remove(name);
        }
        int i = indexOf(name);
        return i < 0 ? null : removeAt(i);
    }

    /** A read-only view that follows later changes. */
    public Map<String, JsonValue> asMap() {
        return Collections.unmodifiableMap(new View());
    }

    /** The members in order. The iterator can remove, and its entries can set a value. */
    @Override
    public Iterator<Map.Entry<String, JsonValue>> iterator() {
        return members != null ? members.entrySet().iterator() : new SmallIterator();
    }

    @Override
    public JsonObject deepCopy() {
        JsonObject copy = new JsonObject();
        if (members != null) {
            LinkedHashMap<String, JsonValue> map = new LinkedHashMap<>(Math.max(16, members.size() * 2));
            members.forEach((name, value) -> map.put(name, value.deepCopy()));
            copy.members = map;
        } else if (size > 0) {
            copy.names = Arrays.copyOf(names, size);
            copy.hashes = Arrays.copyOf(hashes, size);
            copy.values = new JsonValue[size];
            for (int i = 0; i < size; i++) {
                copy.values[i] = values[i].deepCopy();
            }
            copy.size = size;
        }
        return copy;
    }

    /** Member order does not matter. The same rule as {@link Map#equals}. */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof JsonObject object) || object.size() != size()) {
            return false;
        }
        if (members != null) {
            for (Map.Entry<String, JsonValue> member : members.entrySet()) {
                if (!sameMember(object, member.getKey(), member.getValue())) {
                    return false;
                }
            }
        } else {
            for (int i = 0; i < size; i++) {
                if (!sameMember(object, names[i], values[i])) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean sameMember(JsonObject object, String name, JsonValue value) {
        JsonValue theirs = object.find(name);
        return value == null ? theirs == null && object.has(name) : value.equals(theirs);
    }

    /** The same rule as {@link Map#hashCode}. */
    @Override
    public int hashCode() {
        if (members != null) {
            return members.hashCode();
        }
        int hash = 0;
        for (int i = 0; i < size; i++) {
            hash += names[i].hashCode() ^ Objects.hashCode(values[i]);
        }
        return hash;
    }

    /** Iterates the small form, as the entry iterator of a {@link LinkedHashMap} would. */
    private final class SmallIterator implements Iterator<Map.Entry<String, JsonValue>> {
        private int next;
        private int last = -1;
        private int expected = modCount;
        /** The size at the last step: whether there was a next member then, as a map iterator knows it. */
        private int limit = size;

        @Override
        public boolean hasNext() {
            return next < limit;
        }

        @Override
        public Map.Entry<String, JsonValue> next() {
            if (modCount != expected) {
                throw new ConcurrentModificationException();
            }
            if (next >= size) {
                throw new NoSuchElementException();
            }
            last = next++;
            limit = size;
            return new Member(last);
        }

        @Override
        public void remove() {
            if (last < 0) {
                throw new IllegalStateException();
            }
            if (modCount != expected) {
                throw new ConcurrentModificationException();
            }
            removeAt(last);
            next = last;
            last = -1;
            expected = modCount;
            limit = size;
        }
    }

    /** One member, as handed out by the small-form iterator. */
    private final class Member implements Map.Entry<String, JsonValue> {
        private final String name;
        private final int index;
        /** {@link #modCount} when made: while it is unchanged, the member is still at {@link #index}. */
        private final int mod;
        /** The value when this entry was made, or last set through it. */
        private JsonValue value;

        Member(int index) {
            this.name = names[index];
            this.index = index;
            this.mod = modCount;
            this.value = values[index];
        }

        @Override
        public String getKey() {
            return name;
        }

        @Override
        public JsonValue getValue() {
            // While the member is still there, the entry shows its current value, as a map entry does.
            if (mod == modCount) {
                return values[index];
            }
            JsonValue current = find(name);
            return current != null ? current : value;
        }

        @Override
        public JsonValue setValue(JsonValue replacement) {
            JsonValue previous = getValue();
            if (has(name)) {
                store(name, replacement);
            }
            value = replacement;
            return previous;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Map.Entry<?, ?> entry && name.equals(entry.getKey())
                    && Objects.equals(getValue(), entry.getValue());
        }

        @Override
        public int hashCode() {
            return name.hashCode() ^ Objects.hashCode(getValue());
        }

        @Override
        public String toString() {
            return name + "=" + getValue();
        }
    }

    /** This object seen as a {@link Map}; the base for the read-only views. */
    private final class View extends AbstractMap<String, JsonValue> {
        @Override
        public int size() {
            return JsonObject.this.size();
        }

        @Override
        public boolean containsKey(Object key) {
            return key instanceof String name && has(name);
        }

        @Override
        public JsonValue get(Object key) {
            return key instanceof String name ? find(name) : null;
        }

        @Override
        public Set<Map.Entry<String, JsonValue>> entrySet() {
            return new AbstractSet<>() {
                @Override
                public Iterator<Map.Entry<String, JsonValue>> iterator() {
                    return JsonObject.this.iterator();
                }

                @Override
                public int size() {
                    return JsonObject.this.size();
                }
            };
        }
    }

    @Override
    public String toString() {
        return toJson(WriteOptions.compact());
    }
}
