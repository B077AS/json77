package io.github.b077as.json.internal;

import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonBindException;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonNull;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonString;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.ReadOptions;
import io.github.b077as.json.annotation.JsonAsValue;
import io.github.b077as.json.annotation.JsonCreator;
import io.github.b077as.json.annotation.JsonFormat;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.JsonAdapter;
import io.github.b077as.json.stream.JsonReader;
import io.github.b077as.json.stream.JsonWriter;
import io.github.b077as.json.stream.Token;

import java.io.File;
import java.lang.reflect.AccessibleObject;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.URI;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Currency;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Maps between Java objects and JSON. Thread safe once built. */
public final class Binder {

    private static final Pattern UUID_TEXT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final String MASK = "******";

    private final BindConfig config;
    private final ConcurrentHashMap<Class<?>, ClassModel> models = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Class<?>, Optional<Hierarchy.Membership>> memberships = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Class<?>, Map<String, Class<?>>> variants = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Class<?>, Hierarchy.Tagging> taggings = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Class<?>, EnumModel> enums = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Class<?>, Optional<JsonAdapter<Object>>> writeAdapters = new ConcurrentHashMap<>();
    // Keyed by types declared in code, never by anything from input, so these stay small.
    private final ConcurrentHashMap<Type, Map<java.lang.reflect.TypeVariable<?>, Type>> typeVariables =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Type, Type[]> iterableArguments = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Type, Type[]> mapArguments = new ConcurrentHashMap<>();

    public Binder(BindConfig config) {
        this.config = config.copy();
    }

    /** Whether a class belongs to the JDK. json77 never reflects into those. */
    static boolean isPlatformClass(Class<?> type) {
        String module = type.getModule().getName();
        return module != null && (module.startsWith("java.") || module.startsWith("jdk."));
    }

    ClassModel model(Class<?> type) {
        ClassModel model = models.get(type);
        if (model == null) {
            model = new ClassModel(type, config);
            ClassModel raced = models.putIfAbsent(type, model);
            if (raced != null) {
                model = raced;
            }
        }
        return model;
    }

    private Type[] argumentsOf(Type type, Class<?> target) {
        return (target == Map.class ? mapArguments : iterableArguments)
                .computeIfAbsent(type, t -> Types.argumentsOf(t, target));
    }

    private Hierarchy.Membership membership(Class<?> type) {
        return memberships.computeIfAbsent(type, t -> Optional.ofNullable(Hierarchy.membership(t))).orElse(null);
    }

    /** The JSON Schema (draft 2020-12) of a type, as this mapper reads and writes it. */
    public JsonObject schema(Type type) {
        return new SchemaGenerator(this, config).generate(type);
    }

    /** What a constant is written as: its name, or the result of its {@code @JsonAsValue} method. */
    Object enumValue(Enum<?> constant) {
        return enumModel(constant.getDeclaringClass()).values.get(constant);
    }

    private void writeEnum(Enum<?> constant, JsonWriter out) {
        Object value = enumValue(constant);
        if (value instanceof Number number) {
            out.value(JsonNumber.parse(number.toString()));
        } else {
            out.value(String.valueOf(value));
        }
    }

    // ================================================================== writing

    private static final class Writing {
        final JsonWriter out;
        final IdentityHashMap<Object, Boolean> open = new IdentityHashMap<>();

        Writing(JsonWriter out) {
            this.out = out;
        }

        void enter(Object value) {
            if (open.put(value, Boolean.TRUE) != null) {
                throw new JsonBindException("cycle detected: a " + value.getClass().getName() + " contains itself "
                        + "(use @JsonIgnore on the back reference)");
            }
            if (open.size() > io.github.b077as.json.Limits.HARD_MAX_DEPTH) {
                throw new JsonBindException("the object graph is too deep");
            }
        }

        void exit(Object value) {
            open.remove(value);
        }
    }

    public void write(Object value, JsonWriter out) {
        write(value, null, new Writing(out));
    }

    @SuppressWarnings("unchecked")
    private JsonAdapter<Object> writeAdapter(Class<?> type) {
        if (config.adapters.isEmpty()) {
            return null;
        }
        return writeAdapters.computeIfAbsent(type, t -> {
            JsonAdapter<?> exact = config.adapters.get(t);
            if (exact == null) {
                for (Map.Entry<Class<?>, JsonAdapter<?>> entry : config.adapters.entrySet()) {
                    if (entry.getKey().isAssignableFrom(t)) {
                        exact = entry.getValue();
                        break;
                    }
                }
            }
            return Optional.ofNullable((JsonAdapter<Object>) exact);
        }).orElse(null);
    }

    private void write(Object value, JsonFormat format, Writing writing) {
        JsonWriter out = writing.out;
        if (value == null) {
            out.nullValue();
            return;
        }
        Class<?> type = value.getClass();
        JsonAdapter<Object> adapter = writeAdapter(type);
        if (adapter != null) {
            out.value(adapter.toJson(value));
            return;
        }
        if (value instanceof JsonValue json) {
            out.value(json);
        } else if (value instanceof CharSequence || value instanceof Character) {
            out.value(value.toString());
        } else if (value instanceof Boolean || value instanceof AtomicBoolean) {
            out.value(Boolean.parseBoolean(value.toString()));
        } else if (value instanceof Number number) {
            writeNumber(number, format, writing);
        } else if (value instanceof Enum<?> constant) {
            writeEnum(constant, out);
        } else if (value instanceof byte[] bytes) {
            out.value(Base64.getEncoder().encodeToString(bytes));
        } else if (value instanceof char[] chars) {
            out.value(new String(chars));
        } else if (type.isArray()) {
            writing.enter(value);
            out.beginArray();
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                write(Array.get(value, i), format, writing);
            }
            out.endArray();
            writing.exit(value);
        } else if (value instanceof Optional<?> optional) {
            write(optional.orElse(null), format, writing);
        } else if (value instanceof OptionalInt optional) {
            write(optional.isPresent() ? optional.getAsInt() : null, format, writing);
        } else if (value instanceof OptionalLong optional) {
            write(optional.isPresent() ? optional.getAsLong() : null, format, writing);
        } else if (value instanceof OptionalDouble optional) {
            write(optional.isPresent() ? optional.getAsDouble() : null, format, writing);
        } else if (DateCodec.handles(type)) {
            out.value(DateCodec.write(value, format, config));
        } else if (value instanceof Map<?, ?> map) {
            writeMap(map, format, writing);
        } else if (value instanceof Path || value instanceof File || value instanceof UUID || value instanceof URI
                || value instanceof URL || value instanceof Currency || value instanceof Charset
                || value instanceof Pattern) {
            // Path is also Iterable (of itself), so this must come before the collection branch.
            out.value(value.toString());
        } else if (value instanceof ZoneId zone) {
            out.value(zone.getId());
        } else if (value instanceof Locale locale) {
            out.value(locale.toLanguageTag());
        } else if (value instanceof InetAddress address) {
            out.value(address.getHostAddress());
        } else if (value instanceof AtomicReference<?> reference) {
            writing.enter(value);
            write(reference.get(), format, writing);
            writing.exit(value);
        } else if (value instanceof Iterable<?> iterable) {
            writing.enter(value);
            out.beginArray();
            for (Object item : iterable) {
                write(item, format, writing);
            }
            out.endArray();
            writing.exit(value);
        } else if (value instanceof Iterator<?> iterator) {
            out.beginArray();
            while (iterator.hasNext()) {
                write(iterator.next(), format, writing);
            }
            out.endArray();
        } else if (value instanceof Stream<?> stream) {
            try (stream) {
                write(stream.iterator(), format, writing);
            }
        } else if (value instanceof Throwable) {
            throw new JsonBindException("refusing to serialize a Throwable (it would expose stack traces)");
        } else if (isPlatformClass(type) || type.isHidden()) {
            throw new JsonBindException("cannot serialize " + type.getName() + "; register a JsonAdapter for it");
        } else {
            writeBean(value, format, writing);
        }
    }

    private void writeNumber(Number number, JsonFormat format, Writing writing) {
        JsonWriter out = writing.out;
        boolean asString = format != null && format.asString();
        boolean big = number instanceof Long || number instanceof AtomicLong || number instanceof BigInteger;
        if (asString || big && config.longsAsStrings) {
            out.value(number.toString());
        } else if (number instanceof Integer || number instanceof Long || number instanceof Short
                || number instanceof Byte || number instanceof AtomicInteger || number instanceof AtomicLong) {
            out.value(number.longValue());
        } else if (number instanceof Double d) {
            out.value(d.doubleValue());
        } else if (number instanceof Float f) {
            out.value(f.floatValue());
        } else if (number instanceof BigDecimal d) {
            out.value(d);
        } else if (number instanceof BigInteger i) {
            out.value(i);
        } else {
            out.value(JsonNumber.parse(number.toString()));
        }
    }

    private void writeMap(Map<?, ?> map, JsonFormat format, Writing writing) {
        writing.enter(map);
        JsonWriter out = writing.out;
        out.beginObject();
        Set<String> used = new HashSet<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = keyText(entry.getKey(), format);
            if (!used.add(key)) {
                throw new JsonBindException("two map keys are written as the same member name");
            }
            out.name(key);
            write(entry.getValue(), format, writing);
        }
        out.endObject();
        writing.exit(map);
    }

    private String keyText(Object key, JsonFormat format) {
        if (key == null) {
            throw new JsonBindException("a map with a null key cannot be written");
        }
        if (key instanceof String text) {
            return text;
        }
        JsonAdapter<Object> adapter = writeAdapter(key.getClass());
        JsonValue json = null;
        if (adapter != null) {
            json = adapter.toJson(key);
        } else if (key instanceof Enum<?> constant) {
            return String.valueOf(enumValue(constant));
        } else if (DateCodec.handles(key.getClass())) {
            json = DateCodec.write(key, format, config);
        } else if (key instanceof Number || key instanceof Boolean || key instanceof Character
                || key instanceof UUID || key instanceof URI || key instanceof ZoneId || key instanceof Currency) {
            return key.toString();
        } else if (key instanceof Locale locale) {
            return locale.toLanguageTag();
        }
        if (json != null && (json instanceof JsonString || json instanceof JsonNumber)) {
            return scalarText(json);
        }
        throw new JsonBindException("cannot use " + key.getClass().getName() + " as a map key");
    }

    private static String scalarText(JsonValue value) {
        return value instanceof JsonString string ? string.value() : value.toString();
    }

    private void writeBean(Object value, JsonFormat format, Writing writing) {
        Hierarchy.Membership membership = membership(value.getClass());
        if (membership != null && membership.tagging().envelope()) {
            JsonWriter out = writing.out;
            out.beginObject();
            out.name(membership.tagging().property()).value(membership.name());
            out.name(membership.tagging().content());
            writeMembers(value, null, format, writing);
            out.endObject();
        } else {
            writeMembers(value, membership, format, writing);
        }
    }

    /** {@code membership} is null unless a discriminator has to be written among the members. */
    private void writeMembers(Object value, Hierarchy.Membership membership, JsonFormat format, Writing writing) {
        JsonWriter out = writing.out;
        ClassModel model = model(value.getClass());
        writing.enter(value);
        if (model.asValue != null) {
            write(model.asValue.read(value), model.asValue.format != null ? model.asValue.format : format, writing);
            writing.exit(value);
            return;
        }
        out.beginObject();
        String tag = membership == null ? null : membership.tagging().property();
        if (membership != null) {
            if (!model.outputNames.contains(tag)) {
                out.name(tag).value(membership.name());
            } else {
                // The class has a property of that name: it must agree with the subtype name.
                for (ClassModel.Property property : model.properties) {
                    if (property.serialized() && property.jsonName.equals(tag)
                            && !membership.name().equals(String.valueOf(property.read(value)))) {
                        throw new JsonBindException("property '" + property.jsonName + "' of "
                                + value.getClass().getName() + " clashes with the type discriminator "
                                + "(rename it or use @JsonDiscriminator)");
                    }
                }
            }
        }
        for (ClassModel.Property property : model.properties) {
            if (!property.serialized()) {
                continue;
            }
            Object member = property.read(value);
            Inclusion include = property.include != null ? property.include : model.include;
            if (excluded(member, include)) {
                continue;
            }
            out.name(property.jsonName);
            if (property.secret) {
                out.value(member == null ? null : MASK);
            } else {
                write(member, property.format, writing);
            }
        }
        if (model.extras != null && model.extras.read(value) instanceof Map<?, ?> extras) {
            for (Map.Entry<?, ?> entry : extras.entrySet()) {
                String name = String.valueOf(entry.getKey());
                if (model.outputNames.contains(name) || model.ignoredNames.contains(name)
                        || name.equals(tag)) {
                    throw new JsonBindException("an extra member would overwrite a declared property of "
                            + value.getClass().getName());
                }
                out.name(name);
                write(entry.getValue(), null, writing);
            }
        }
        out.endObject();
        writing.exit(value);
    }

    private static boolean excluded(Object value, Inclusion include) {
        if (include == Inclusion.ALWAYS) {
            return false;
        }
        if (value == null || value instanceof Optional<?> o && o.isEmpty()
                || value instanceof OptionalInt i && i.isEmpty() || value instanceof OptionalLong l && l.isEmpty()
                || value instanceof OptionalDouble d && d.isEmpty() || value == JsonNull.INSTANCE) {
            return true;
        }
        return include == Inclusion.NON_EMPTY && (value instanceof CharSequence s && s.length() == 0
                || value instanceof Collection<?> c && c.isEmpty() || value instanceof Map<?, ?> m && m.isEmpty()
                || value.getClass().isArray() && Array.getLength(value) == 0);
    }

    // ================================================================== reading

    private static final class Reading {
        final ArrayList<Object> path = new ArrayList<>();

        String location() {
            StringBuilder out = new StringBuilder("$");
            for (Object segment : path) {
                if (segment instanceof Integer index) {
                    out.append('[').append(index.intValue()).append(']');
                } else {
                    out.append('.').append(safe((String) segment));
                }
            }
            return out.length() <= 200 ? out.toString() : "$…" + out.substring(out.length() - 200);
        }

        JsonBindException fail(String message) {
            return new JsonBindException(message, null, location());
        }

        JsonBindException fail(String message, Throwable cause) {
            return new JsonBindException(message, cause, location());
        }
    }

    /** Member names come from the input: shorten them and drop anything that could forge a log line. */
    private static String safe(String name) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(name.length(), 40); i++) {
            char c = name.charAt(i);
            out.append(c >= 0x20 && c < 0x7F ? c : '?');
        }
        return name.length() > 40 ? out.append('…').toString() : out.toString();
    }

    public Object read(JsonValue json, Type type) {
        Object result = read(json, type, null, new Reading());
        if (result == null && type instanceof Class<?> c && c.isPrimitive()) {
            throw new JsonBindException("null cannot be read as " + c.getName());
        }
        return result;
    }

    private Object read(JsonValue json, Type type, JsonFormat format, Reading reading) {
        try {
            return convert(json, type, format, reading);
        } catch (JsonBindException e) {
            throw e;
        } catch (JsonException e) {
            throw reading.fail(e.getMessage(), e);
        }
    }

    private Object convert(JsonValue json, Type type, JsonFormat format, Reading reading) {
        Class<?> raw = Types.raw(type);

        if (JsonValue.class.isAssignableFrom(raw)) {
            if (raw.isInstance(json)) {
                return json;
            }
            if (json.isNull()) {
                return null;
            }
            throw reading.fail("expected " + raw.getSimpleName() + " but found " + kind(json));
        }
        JsonAdapter<?> adapter = config.adapters.get(raw);
        if (adapter != null) {
            if (json.isNull()) {
                return null;
            }
            try {
                return adapter.fromJson(json);
            } catch (RuntimeException e) {
                throw reading.fail("the adapter for " + raw.getSimpleName() + " rejected the value", e);
            }
        }
        if (raw == Optional.class) {
            Type element = Types.argumentsOf(type, Optional.class)[0];
            return json.isNull() ? Optional.empty() : Optional.ofNullable(read(json, element, format, reading));
        }
        if (raw == OptionalInt.class) {
            return json.isNull() ? OptionalInt.empty()
                    : OptionalInt.of((Integer) read(json, int.class, format, reading));
        }
        if (raw == OptionalLong.class) {
            return json.isNull() ? OptionalLong.empty()
                    : OptionalLong.of((Long) read(json, long.class, format, reading));
        }
        if (raw == OptionalDouble.class) {
            return json.isNull() ? OptionalDouble.empty()
                    : OptionalDouble.of((Double) read(json, double.class, format, reading));
        }
        if (json.isNull()) {
            if (raw.isPrimitive()) {
                throw reading.fail("null cannot be read as " + raw.getName());
            }
            return null;
        }

        if (raw == String.class) {
            if (config.coerceScalars && (json.kind() == JsonValue.Kind.NUMBER
                    || json.kind() == JsonValue.Kind.BOOLEAN)) {
                return json.toString();
            }
            return text(json, reading);
        }
        if (raw == boolean.class || raw == Boolean.class) {
            return bool(json, reading);
        }
        if (raw == int.class || raw == Integer.class) {
            return number(json, format, reading).intValue();
        }
        if (raw == long.class || raw == Long.class) {
            return number(json, format, reading).longValue();
        }
        if (raw == double.class || raw == Double.class) {
            return number(json, format, reading).doubleValue();
        }
        if (raw == float.class || raw == Float.class) {
            JsonNumber number = number(json, format, reading);
            float value = (float) number.doubleValue();
            if (Float.isInfinite(value) && number.isFinite()) {
                throw reading.fail("number is out of range for a float");
            }
            return value;
        }
        if (raw == short.class || raw == Short.class) {
            return (short) bounded(number(json, format, reading), Short.MIN_VALUE, Short.MAX_VALUE, reading);
        }
        if (raw == byte.class || raw == Byte.class) {
            return (byte) bounded(number(json, format, reading), Byte.MIN_VALUE, Byte.MAX_VALUE, reading);
        }
        if (raw == char.class || raw == Character.class) {
            String text = text(json, reading);
            if (text.length() != 1) {
                throw reading.fail("expected a single character");
            }
            return text.charAt(0);
        }
        if (raw.isEnum()) {
            return readEnum(json, raw, reading);
        }
        if (DateCodec.handles(raw)) {
            return DateCodec.read(json, raw, format, config);
        }
        if (raw.isArray()) {
            return readArray(json, type, raw, format, reading);
        }
        if (raw == Object.class || raw == java.io.Serializable.class || raw == Comparable.class
                || raw == CharSequence.class || raw == Number.class) {
            // Only ever plain JSON types: a declared Comparable never turns into, say, a File.
            Object plain = plain(json);
            if (!raw.isInstance(plain)) {
                throw reading.fail("a " + kind(json) + " cannot be read as " + raw.getSimpleName());
            }
            return plain;
        }
        if (raw == Iterable.class || Collection.class.isAssignableFrom(raw)) {
            return readCollection(json, type, raw, format, reading);
        }
        if (Map.class.isAssignableFrom(raw)) {
            return readMap(json, type, raw, format, reading);
        }
        if (isPlatformClass(raw)) {
            return readJdk(json, type, raw, format, reading);
        }
        if (Hierarchy.isBase(raw)) {
            return readSubtype(json, type, raw, reading);
        }
        if (raw.isInterface() || Modifier.isAbstract(raw.getModifiers())) {
            throw reading.fail("cannot instantiate " + raw.getName()
                    + ": make it sealed, add @JsonSubTypes, or register a JsonAdapter");
        }
        return readBean(unwrap(json, raw), type, raw, reading);
    }

    private static String kind(JsonValue json) {
        return json.kind().name().toLowerCase(Locale.ROOT);
    }

    private static String text(JsonValue json, Reading reading) {
        if (json instanceof JsonString string) {
            return string.value();
        }
        throw reading.fail("expected string but found " + kind(json));
    }

    private boolean bool(JsonValue json, Reading reading) {
        if (json.kind() == JsonValue.Kind.BOOLEAN) {
            return json.asBoolean();
        }
        if (config.coerceScalars && json instanceof JsonString string
                && (string.value().equals("true") || string.value().equals("false"))) {
            return string.value().equals("true");
        }
        throw reading.fail("expected boolean but found " + kind(json));
    }

    private JsonNumber number(JsonValue json, JsonFormat format, Reading reading) {
        if (json instanceof JsonNumber number) {
            return number;
        }
        if (json instanceof JsonString string
                && (config.coerceScalars || config.longsAsStrings || format != null && format.asString())) {
            return numberInText(string.value(), reading);
        }
        throw reading.fail("expected number but found " + kind(json));
    }

    /** A number inside a string gets the same grammar and limits as a number token. */
    private static JsonNumber numberInText(String text, Reading reading) {
        if (!JsonNumber.isJsonNumber(text)) {
            throw reading.fail("expected a number");
        }
        try (JsonReader in = JsonReader.of(text, ReadOptions.defaults())) {
            if (in.peek() != Token.NUMBER) {
                throw reading.fail("expected a number");
            }
            return in.nextNumber();
        }
    }

    private static long bounded(JsonNumber number, long min, long max, Reading reading) {
        long value = number.longValue();
        if (value < min || value > max) {
            throw reading.fail("number is out of range " + min + ".." + max);
        }
        return value;
    }

    private static Object plain(JsonValue json) {
        return switch (json.kind()) {
            case NULL -> null;
            case BOOLEAN -> json.asBoolean();
            case STRING -> json.asString();
            case NUMBER -> plainNumber(json.asNumber());
            case ARRAY -> {
                List<Object> list = new ArrayList<>(json.asArray().size());
                for (JsonValue item : json.asArray()) {
                    list.add(plain(item));
                }
                yield list;
            }
            case OBJECT -> {
                Map<String, Object> map = new LinkedHashMap<>();
                for (Map.Entry<String, JsonValue> entry : json.asObject()) {
                    map.put(entry.getKey(), plain(entry.getValue()));
                }
                yield map;
            }
        };
    }

    /** Integer, Long or BigInteger; Double if that is exact, otherwise BigDecimal. */
    private static Number plainNumber(JsonNumber number) {
        if (!number.isFinite()) {
            return number.doubleValue();
        }
        if (number.isIntegerLiteral()) {
            BigInteger integer = number.bigIntegerValue();
            if (integer.bitLength() < 32) {
                return integer.intValue();
            }
            return integer.bitLength() < 64 ? (Number) integer.longValue() : integer;
        }
        BigDecimal decimal = number.bigDecimalValue();
        double value = decimal.doubleValue();
        if (Double.isFinite(value) && BigDecimal.valueOf(value).compareTo(decimal) == 0) {
            return value == 0 && number.text().startsWith("-") ? -0.0d : value;
        }
        return decimal;
    }

    // ------------------------------------------------------------------ JDK types

    private Object readJdk(JsonValue json, Type type, Class<?> raw, JsonFormat format, Reading reading) {
        if (raw == BigDecimal.class) {
            return number(json, format, reading).bigDecimalValue();
        }
        if (raw == BigInteger.class) {
            return number(json, format, reading).bigIntegerValue();
        }
        if (raw == AtomicInteger.class) {
            return new AtomicInteger(number(json, format, reading).intValue());
        }
        if (raw == AtomicLong.class) {
            return new AtomicLong(number(json, format, reading).longValue());
        }
        if (raw == AtomicBoolean.class) {
            return new AtomicBoolean(bool(json, reading));
        }
        if (raw == AtomicReference.class) {
            Type element = Types.argumentsOf(type, AtomicReference.class)[0];
            return new AtomicReference<>(read(json, element, format, reading));
        }
        if (raw == StringBuilder.class) {
            return new StringBuilder(text(json, reading));
        }
        if (raw == StringBuffer.class) {
            return new StringBuffer(text(json, reading));
        }
        try {
            if (raw == UUID.class) {
                String text = text(json, reading);
                if (!UUID_TEXT.matcher(text).matches()) {
                    throw reading.fail("invalid UUID");
                }
                return UUID.fromString(text);
            }
            if (raw == URI.class) {
                return new URI(text(json, reading));
            }
            if (raw == URL.class) {
                URI uri = new URI(text(json, reading));
                // file:, jar: and friends would let input point code at local resources.
                if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                    throw reading.fail("only http and https URLs are accepted");
                }
                return uri.toURL();
            }
            if (raw == Locale.class) {
                String text = text(json, reading);
                Locale locale = new Locale.Builder().setLanguageTag(text).build();
                return locale;
            }
            if (raw == Currency.class) {
                return Currency.getInstance(text(json, reading));
            }
            if (raw == ZoneId.class || raw == ZoneOffset.class) {
                String text = text(json, reading);
                if (text.length() > 64) {
                    throw reading.fail("invalid time zone");
                }
                return raw == ZoneOffset.class ? ZoneOffset.of(text) : ZoneId.of(text);
            }
        } catch (JsonException e) {
            throw e;
        } catch (Exception e) {
            // The JDK message repeats the input, so it is left out.
            throw reading.fail("invalid " + raw.getSimpleName() + " value");
        }
        throw reading.fail("refusing to create " + raw.getName() + " from input; register a JsonAdapter if you "
                + "really need it");
    }

    // ------------------------------------------------------------------ containers

    private static JsonArray array(JsonValue json, Reading reading) {
        if (json instanceof JsonArray array) {
            return array;
        }
        throw reading.fail("expected array but found " + kind(json));
    }

    private static JsonObject object(JsonValue json, Reading reading) {
        if (json instanceof JsonObject object) {
            return object;
        }
        throw reading.fail("expected object but found " + kind(json));
    }

    private Object readArray(JsonValue json, Type type, Class<?> raw, JsonFormat format, Reading reading) {
        if (raw == byte[].class && json instanceof JsonString string) {
            try {
                return Base64.getDecoder().decode(string.value());
            } catch (IllegalArgumentException e) {
                throw reading.fail("invalid base64");
            }
        }
        if (raw == char[].class && json instanceof JsonString string) {
            return string.value().toCharArray();
        }
        JsonArray array = array(json, reading);
        Type element = type instanceof java.lang.reflect.GenericArrayType generic
                ? generic.getGenericComponentType() : raw.getComponentType();
        Object result = Array.newInstance(raw.getComponentType(), array.size());
        for (int i = 0; i < array.size(); i++) {
            reading.path.add(i);
            Array.set(result, i, read(array.get(i), element, format, reading));
            reading.path.remove(reading.path.size() - 1);
        }
        return result;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Collection<Object> newCollection(Class<?> raw, Class<?> element, Reading reading) {
        if (raw == List.class || raw == Collection.class || raw == Iterable.class || raw == ArrayList.class) {
            return new ArrayList<>();
        }
        if (raw == Set.class || raw == LinkedHashSet.class) {
            return new LinkedHashSet<>();
        }
        if (raw == HashSet.class) {
            return new HashSet<>();
        }
        if (raw == java.util.SortedSet.class || raw == java.util.NavigableSet.class || raw == TreeSet.class) {
            return new TreeSet<>();
        }
        if (raw == java.util.Queue.class || raw == java.util.Deque.class || raw == ArrayDeque.class) {
            return new ArrayDeque<>();
        }
        if (raw == LinkedList.class) {
            return new LinkedList<>();
        }
        if (raw == PriorityQueue.class) {
            return new PriorityQueue<>();
        }
        if (raw == CopyOnWriteArrayList.class) {
            return new CopyOnWriteArrayList<>();
        }
        if (raw == CopyOnWriteArraySet.class) {
            return new CopyOnWriteArraySet<>();
        }
        if (raw == ConcurrentLinkedQueue.class) {
            return new ConcurrentLinkedQueue<>();
        }
        if (raw == EnumSet.class && element.isEnum()) {
            return (Collection) EnumSet.noneOf((Class<Enum>) element);
        }
        return (Collection<Object>) userContainer(raw, reading);
    }

    private static Object userContainer(Class<?> raw, Reading reading) {
        if (!isPlatformClass(raw) && !raw.isInterface() && !Modifier.isAbstract(raw.getModifiers())) {
            try {
                Constructor<?> constructor = raw.getDeclaredConstructor();
                constructor.setAccessible(true);
                return constructor.newInstance();
            } catch (ReflectiveOperationException | RuntimeException e) {
                throw reading.fail("cannot create " + raw.getName(), e);
            }
        }
        throw reading.fail("unsupported container type " + raw.getName());
    }

    private Object readCollection(JsonValue json, Type type, Class<?> raw, JsonFormat format, Reading reading) {
        JsonArray array = array(json, reading);
        Type element = argumentsOf(type, Iterable.class)[0];
        Collection<Object> result = newCollection(raw, Types.raw(element), reading);
        for (int i = 0; i < array.size(); i++) {
            reading.path.add(i);
            Object item = read(array.get(i), element, format, reading);
            try {
                result.add(item);
            } catch (NullPointerException | ClassCastException | IllegalArgumentException e) {
                throw reading.fail(raw.getSimpleName() + " cannot hold this element", e);
            }
            reading.path.remove(reading.path.size() - 1);
        }
        return result;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private Map<Object, Object> newMap(Class<?> raw, Class<?> key, Reading reading) {
        if (raw == Map.class || raw == LinkedHashMap.class) {
            return new LinkedHashMap<>();
        }
        if (raw == HashMap.class) {
            return new HashMap<>();
        }
        if (raw == java.util.SortedMap.class || raw == java.util.NavigableMap.class || raw == TreeMap.class) {
            return new TreeMap<>();
        }
        if (raw == java.util.concurrent.ConcurrentMap.class || raw == ConcurrentHashMap.class) {
            return new ConcurrentHashMap<>();
        }
        if (raw == java.util.concurrent.ConcurrentNavigableMap.class || raw == ConcurrentSkipListMap.class) {
            return new ConcurrentSkipListMap<>();
        }
        if (raw == EnumMap.class && key.isEnum()) {
            return new EnumMap((Class<Enum>) key);
        }
        return (Map<Object, Object>) userContainer(raw, reading);
    }

    private Object readMap(JsonValue json, Type type, Class<?> raw, JsonFormat format, Reading reading) {
        JsonObject object = object(json, reading);
        Type[] arguments = argumentsOf(type, Map.class);
        Class<?> keyClass = Types.raw(arguments[0]);
        Map<Object, Object> result = newMap(raw, keyClass, reading);
        for (Map.Entry<String, JsonValue> entry : object) {
            reading.path.add(entry.getKey());
            Object key = readKey(entry.getKey(), arguments[0], format, reading);
            Object value = read(entry.getValue(), arguments[1], format, reading);
            try {
                if (result.containsKey(key)) {
                    throw reading.fail("two member names map to the same key");
                }
                result.put(key, value);
            } catch (NullPointerException | ClassCastException e) {
                throw reading.fail(raw.getSimpleName() + " cannot hold this entry", e);
            }
            reading.path.remove(reading.path.size() - 1);
        }
        return result;
    }

    private Object readKey(String name, Type type, JsonFormat format, Reading reading) {
        Class<?> raw = Types.raw(type);
        if (raw == String.class || raw == Object.class || raw == CharSequence.class || raw == Comparable.class) {
            return name;
        }
        if (!config.adapters.containsKey(raw) && Number.class.isAssignableFrom(raw)) {
            return read(numberInText(name, reading), raw, format, reading);
        }
        if (raw == Boolean.class && (name.equals("true") || name.equals("false"))) {
            return name.equals("true");
        }
        return read(new JsonString(name), type, format, reading);
    }

    // ------------------------------------------------------------------ enums

    private static final class EnumModel {
        /** Constant to the JSON value it is written as. */
        final Map<Enum<?>, Object> values = new HashMap<>();
        /** Text in the input to constant. */
        final Map<String, Enum<?>> constants = new HashMap<>();
        Method creator;
        /** Jackson's {@code @JsonEnumDefaultValue}. */
        Enum<?> fallback;
    }

    private EnumModel enumModel(Class<?> type) {
        return enums.computeIfAbsent(type, Binder::buildEnum);
    }

    private static EnumModel buildEnum(Class<?> type) {
        EnumModel model = new EnumModel();
        AccessibleObject valueMember = null;
        for (Method method : type.getDeclaredMethods()) {
            boolean isStatic = Modifier.isStatic(method.getModifiers());
            if (!isStatic && method.getParameterCount() == 0 && (method.isAnnotationPresent(JsonAsValue.class)
                    || Foreign.jackson(method, "JsonValue") != null)) {
                valueMember = method;
                method.setAccessible(true);
            }
            if (isStatic && method.getParameterCount() == 1 && (method.isAnnotationPresent(JsonCreator.class)
                    || Foreign.jackson(method, "JsonCreator") != null)) {
                model.creator = method;
                method.setAccessible(true);
            }
        }
        for (Field field : type.getDeclaredFields()) {
            if (!Modifier.isStatic(field.getModifiers()) && (field.isAnnotationPresent(JsonAsValue.class)
                    || Foreign.jackson(field, "JsonValue") != null)) {
                valueMember = field;
                field.setAccessible(true);
            }
        }
        for (Object constant : type.getEnumConstants()) {
            Enum<?> value = (Enum<?>) constant;
            try {
                Field field = type.getField(value.name());
                ClassModel.Property annotations = new ClassModel.Property(value.name());
                annotations.annotate(field);
                Object written = annotations.explicitName != null ? annotations.explicitName : value.name();
                if (valueMember instanceof Method method) {
                    written = method.invoke(value);
                } else if (valueMember instanceof Field member) {
                    written = member.get(value);
                }
                model.values.put(value, written);
                List<String> names = new ArrayList<>(annotations.aliases);
                names.add(String.valueOf(written));
                for (String name : names) {
                    Enum<?> previous = model.constants.put(name, value);
                    if (previous != null && previous != value) {
                        throw new JsonBindException("two constants of " + type.getName() + " share a JSON name");
                    }
                }
                if (Foreign.jackson(field, "JsonEnumDefaultValue") != null) {
                    model.fallback = value;
                }
            } catch (ReflectiveOperationException e) {
                throw new JsonBindException("cannot inspect enum " + type.getName(), e, null);
            }
        }
        return model;
    }

    private Object readEnum(JsonValue json, Class<?> type, Reading reading) {
        EnumModel model = enumModel(type);
        if (model.creator != null) {
            Object argument = read(json, model.creator.getGenericParameterTypes()[0], null, reading);
            return invoke(model.creator, new Object[] {argument}, type, reading);
        }
        if (json.kind() != JsonValue.Kind.STRING && json.kind() != JsonValue.Kind.NUMBER) {
            throw reading.fail("expected an enum name but found " + kind(json));
        }
        Enum<?> constant = model.constants.get(scalarText(json));
        if (constant == null && model.fallback != null) {
            return model.fallback;
        }
        if (constant == null && !config.unknownEnumAsNull) {
            throw reading.fail("unknown value for " + type.getSimpleName() + ", expected one of "
                    + model.constants.keySet().stream().sorted().toList());
        }
        return constant;
    }

    // ------------------------------------------------------------------ objects

    private Object readSubtype(JsonValue json, Type type, Class<?> base, Reading reading) {
        JsonObject object = object(json, reading);
        Hierarchy.Tagging tagging = taggings.computeIfAbsent(base, Hierarchy::tagging);
        String discriminator = tagging.property();
        Map<String, Class<?>> known = variants.computeIfAbsent(base, Hierarchy::variants);
        JsonValue tag = object.opt(discriminator).orElse(null);
        Class<?> subtype;
        if (tag == null && !base.isInterface() && !Modifier.isAbstract(base.getModifiers())) {
            subtype = base;
        } else {
            if (!(tag instanceof JsonString string) || (subtype = known.get(string.value())) == null) {
                throw reading.fail("member '" + discriminator + "' must be one of " + known.keySet());
            }
        }
        if (config.adapters.containsKey(subtype)) {
            return convert(object, subtype, null, reading);
        }
        if (subtype.isEnum()) {
            throw reading.fail("enum subtypes are not supported");
        }
        Type resolved = subtype == base ? type : Types.subtypeOf(type, subtype);
        if (!tagging.envelope()) {
            return readBean(object, resolved, subtype, reading);
        }
        if (config.failOnUnknown) {
            for (String name : object.names()) {
                if (!name.equals(discriminator) && !name.equals(tagging.content())) {
                    throw reading.fail("unknown member '" + safe(name) + "' beside " + discriminator);
                }
            }
        }
        reading.path.add(tagging.content());
        Object result = readBean(payload(object, tagging), resolved, subtype, reading);
        reading.path.remove(reading.path.size() - 1);
        return result;
    }

    /** An envelope may leave the payload out, or send null, for a type with nothing in it. */
    private static JsonValue payload(JsonObject envelope, Hierarchy.Tagging tagging) {
        JsonValue content = envelope.opt(tagging.content()).orElse(null);
        return content == null || content.isNull() ? new JsonObject() : content;
    }

    /** Reading one subtype directly also accepts it wrapped in its envelope, as it is written. */
    private JsonValue unwrap(JsonValue json, Class<?> type) {
        Hierarchy.Membership membership = membership(type);
        if (membership == null || !membership.tagging().envelope() || !(json instanceof JsonObject object)) {
            return json;
        }
        Hierarchy.Tagging tagging = membership.tagging();
        boolean wrapped = object.opt(tagging.property()).orElse(null) instanceof JsonString name
                && membership.names().contains(name.value())
                && object.size() <= (object.has(tagging.content()) ? 2 : 1);
        return wrapped ? payload(object, tagging) : json;
    }

    private static Object defaultValue(Class<?> type) {
        if (type.isPrimitive()) {
            return Array.get(Array.newInstance(type, 1), 0);
        }
        if (type == Optional.class) {
            return Optional.empty();
        }
        if (type == OptionalInt.class) {
            return OptionalInt.empty();
        }
        if (type == OptionalLong.class) {
            return OptionalLong.empty();
        }
        return type == OptionalDouble.class ? OptionalDouble.empty() : null;
    }

    private static Object invoke(Executable creator, Object[] arguments, Class<?> type, Reading reading) {
        try {
            return creator instanceof Constructor<?> constructor
                    ? constructor.newInstance(arguments)
                    : ((Method) creator).invoke(null, arguments);
        } catch (InvocationTargetException e) {
            throw reading.fail("the constructor of " + type.getSimpleName() + " rejected the input", e.getCause());
        } catch (ReflectiveOperationException | IllegalArgumentException e) {
            throw reading.fail("cannot construct " + type.getName(), e);
        }
    }

    /** Members that are absent are not set, so the builder's own defaults apply to them. */
    private static Object build(ClassModel model, Object[] values, boolean[] present, Map<String, Object> extras,
                                Class<?> type, Reading reading) {
        try {
            Object builder = model.builderFactory.invoke(null);
            for (ClassModel.Property property : model.properties) {
                if (property.extras && !extras.isEmpty()) {
                    property.builderMethod.invoke(builder, extras);
                } else if (present[property.index]) {
                    property.builderMethod.invoke(builder, values[property.index]);
                    present[property.index] = false;
                }
            }
            return model.builderBuild.invoke(builder);
        } catch (InvocationTargetException e) {
            throw reading.fail("the builder of " + type.getSimpleName() + " rejected the input", e.getCause());
        } catch (ReflectiveOperationException | IllegalArgumentException e) {
            throw reading.fail("cannot build " + type.getName(), e);
        }
    }

    private Object readBean(JsonValue json, Type type, Class<?> raw, Reading reading) {
        ClassModel model = model(raw);
        Map<java.lang.reflect.TypeVariable<?>, Type> variables = typeVariables.computeIfAbsent(type, Types::variables);
        if (model.asValue != null || model.delegatingCreator) {
            if (model.creator == null || model.creator.getParameterCount() != 1) {
                throw reading.fail(raw.getName() + " needs a one-argument creator to be read from a value");
            }
            Type parameter = Types.substitute(model.creator.getGenericParameterTypes()[0], variables);
            Object argument = read(json, parameter, model.asValue == null ? null : model.asValue.format, reading);
            return invoke(model.creator, new Object[] {argument}, raw, reading);
        }
        JsonObject object = object(json, reading);
        Hierarchy.Membership found = membership(raw);
        // Only a discriminator that sits among the members concerns us here.
        Hierarchy.Membership membership = found == null || found.tagging().envelope() ? null : found;

        // By property position; present[] tells an explicit null from an absent member.
        Object[] values = new Object[model.properties.size()];
        boolean[] present = new boolean[values.length];
        Map<String, Object> extras = model.extras == null ? Map.of() : new LinkedHashMap<>();
        for (Map.Entry<String, JsonValue> entry : object) {
            String name = entry.getKey();
            ClassModel.Property property = model.byInputName.get(name);
            if (property == null) {
                if (membership != null && name.equals(membership.tagging().property())) {
                    if (!(entry.getValue() instanceof JsonString tag) || !membership.names().contains(tag.value())) {
                        throw reading.fail("member '" + safe(name) + "' does not match " + raw.getSimpleName());
                    }
                } else if (model.ignoredNames.contains(name)) {
                    continue;
                } else if (model.extras != null) {
                    Type valueType = argumentsOf(Types.substitute(model.extras.type, variables), Map.class)[1];
                    reading.path.add(name);
                    extras.put(name, read(entry.getValue(), valueType, null, reading));
                    reading.path.remove(reading.path.size() - 1);
                } else if (model.strict) {
                    throw reading.fail("unknown member '" + safe(name) + "' for " + raw.getSimpleName());
                }
                continue;
            }
            if (!property.deserialized()) {
                if (model.strict) {
                    throw reading.fail("member '" + safe(name) + "' is read-only");
                }
                continue;
            }
            if (present[property.index]) {
                throw reading.fail("property '" + property.jsonName + "' is given twice (name and alias)");
            }
            reading.path.add(name);
            Type declared = Types.substitute(property.type, variables);
            values[property.index] = read(entry.getValue(), declared, property.format, reading);
            present[property.index] = true;
            reading.path.remove(reading.path.size() - 1);
        }

        for (ClassModel.Property property : model.properties) {
            if (property.required && property.deserialized() && values[property.index] == null) {
                throw reading.fail("missing required member '" + property.jsonName + "'");
            }
        }

        Object instance;
        if (model.creator != null) {
            Object[] arguments = new Object[model.creator.getParameterCount()];
            Class<?>[] parameterTypes = model.creator.getParameterTypes();
            for (ClassModel.Property property : model.creatorProperties) {
                int index = property.creatorIndex;
                if (property.extras) {
                    arguments[index] = extras;
                } else if (present[property.index]) {
                    Object value = values[property.index];
                    present[property.index] = false;
                    arguments[index] = value == null ? defaultValue(parameterTypes[index]) : value;
                } else {
                    Object fallback = defaultValue(parameterTypes[index]);
                    boolean optional = fallback != null && !parameterTypes[index].isPrimitive();
                    if (config.failOnMissing && property.deserialized() && !optional) {
                        throw reading.fail("missing member '" + property.jsonName + "'");
                    }
                    arguments[index] = fallback;
                }
            }
            instance = invoke(model.creator, arguments, raw, reading);
        } else if (model.builderFactory != null) {
            instance = build(model, values, present, extras, raw, reading);
        } else if (model.noArgs != null) {
            instance = invoke(model.noArgs, new Object[0], raw, reading);
        } else {
            throw reading.fail(raw.getName() + " has no usable constructor: add a no-argument one or @JsonCreator, "
                    + "or compile with -parameters");
        }

        for (ClassModel.Property property : model.properties) {
            if (!present[property.index]) {
                continue;
            }
            Object value = values[property.index];
            if (property.writable()) {
                property.write(instance, value);
            } else if (!java.util.Objects.equals(property.read(instance), value)) {
                throw reading.fail("'" + property.jsonName + "' is a final field of " + raw.getSimpleName()
                        + ": add a @JsonCreator constructor");
            }
        }
        if (model.extras != null && model.extras.creatorIndex < 0 && !extras.isEmpty()) {
            if (model.extras.writable()) {
                model.extras.write(instance, extras);
            } else {
                @SuppressWarnings("unchecked")
                Map<String, Object> existing = (Map<String, Object>) model.extras.read(instance);
                existing.putAll(extras);
            }
        }
        return instance;
    }
}
