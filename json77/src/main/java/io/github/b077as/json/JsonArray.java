package io.github.b077as.json;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.stream.Stream;

/** A mutable JSON array. */
public final class JsonArray implements JsonValue, Iterable<JsonValue> {

    private final ArrayList<JsonValue> items;

    public JsonArray() {
        items = new ArrayList<>();
    }

    private JsonArray(ArrayList<JsonValue> items) {
        this.items = items;
    }

    /** {@code JsonArray.of("a", "b")}, {@code JsonArray.of(1, 2, true, null)}. Any Java value works. */
    public static JsonArray of(Object... values) {
        JsonArray array = new JsonArray();
        if (values == null) {
            // of(null) passes a null array, but means one null element.
            array.items.add(JsonNull.INSTANCE);
            return array;
        }
        for (Object value : values) {
            array.items.add(JsonObject.wrap(value));
        }
        return array;
    }

    /** Appends any Java values. */
    public JsonArray with(Object... values) {
        items.addAll(of(values).items);
        return this;
    }

    @Override
    public Kind kind() {
        return Kind.ARRAY;
    }

    @Override
    public JsonArray asArray() {
        return this;
    }

    public int size() {
        return items.size();
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }

    public JsonValue get(int index) {
        if (index < 0 || index >= items.size()) {
            throw new JsonException("no element " + index + " in an array of " + items.size());
        }
        return items.get(index);
    }

    public String getString(int index) {
        return get(index).asString();
    }

    public int getInt(int index) {
        return get(index).asInt();
    }

    public long getLong(int index) {
        return get(index).asLong();
    }

    public double getDouble(int index) {
        return get(index).asDouble();
    }

    public BigDecimal getBigDecimal(int index) {
        return get(index).asBigDecimal();
    }

    public boolean getBoolean(int index) {
        return get(index).asBoolean();
    }

    public JsonObject getObject(int index) {
        return get(index).asObject();
    }

    public JsonArray getArray(int index) {
        return get(index).asArray();
    }

    public JsonArray add(JsonValue value) {
        if (value == this) {
            throw new JsonException("an array cannot contain itself");
        }
        items.add(value == null ? JsonNull.INSTANCE : value);
        return this;
    }

    public JsonArray add(String value) {
        return add(JsonValue.of(value));
    }

    public JsonArray add(long value) {
        return add(JsonValue.of(value));
    }

    public JsonArray add(double value) {
        return add(JsonValue.of(value));
    }

    public JsonArray add(boolean value) {
        return add(JsonValue.of(value));
    }

    public JsonArray addNull() {
        return add(JsonNull.INSTANCE);
    }

    public JsonArray set(int index, JsonValue value) {
        get(index);
        if (value == this) {
            throw new JsonException("an array cannot contain itself");
        }
        items.set(index, value == null ? JsonNull.INSTANCE : value);
        return this;
    }

    /** Inserts before {@code index}; {@code index == size()} appends. */
    public JsonArray insert(int index, JsonValue value) {
        if (index < 0 || index > items.size()) {
            throw new JsonException("cannot insert at " + index + " in an array of " + items.size());
        }
        if (value == this) {
            throw new JsonException("an array cannot contain itself");
        }
        items.add(index, value == null ? JsonNull.INSTANCE : value);
        return this;
    }

    public JsonValue remove(int index) {
        get(index);
        return items.remove(index);
    }

    public Stream<JsonValue> stream() {
        return items.stream();
    }

    public List<JsonValue> asList() {
        return Collections.unmodifiableList(items);
    }

    @Override
    public Iterator<JsonValue> iterator() {
        return items.iterator();
    }

    @Override
    public JsonArray deepCopy() {
        ArrayList<JsonValue> copy = new ArrayList<>(items.size());
        for (JsonValue item : items) {
            copy.add(item.deepCopy());
        }
        return new JsonArray(copy);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof JsonArray array && items.equals(array.items);
    }

    @Override
    public int hashCode() {
        return items.hashCode();
    }

    @Override
    public String toString() {
        return toJson(WriteOptions.compact());
    }
}
