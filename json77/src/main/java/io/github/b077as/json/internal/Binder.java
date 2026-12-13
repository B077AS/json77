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
    private final ConcurrentHashMap<Type, Type[]> propertyTypes = new ConcurrentHashMap<>();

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
                return raced;
            }
            // Bind every @JsonDefault now, so that one that does not fit fails on first use of the
            // class. Published first: a default may hold an object of this same class.
            try {
                for (ClassModel.Property property : model.properties) {
                    if (property.defaultJson != null && !property.ignored) {
                        defaultObject(property, type);
                    }
                }
            } catch (RuntimeException e) {
                models.remove(type, model);
                throw e;
            }
        }
        return model;
    }

    /** A {@code @JsonDefault} bound to the declared type of its property, made once. */
    private Object defaultObject(ClassModel.Property property, Class<?> owner) {
        Object value = property.defaultObject;
        if (value == ClassModel.UNSET) {
            try {
                Reading reading = new Reading();
                reading.path.add(property.jsonName);
                reading.defaults = 1;
                value = read(property.defaultJson, property.type, property.format, reading);
                if (value == null && Types.raw(property.type).isPrimitive()) {
                    throw reading.fail("null cannot be read as " + Types.raw(property.type).getName());
                }
            } catch (JsonException e) {
                throw new JsonBindException("@JsonDefault of '" + property.javaName + "' in " + owner.getName()
                        + " does not fit the property: " + e.getMessage(), e, null);
            }
            property.defaultObject = value;
        }
        return value;
    }

    /** See {@code Json77.secretNames}. */
    public Set<String> secretNames(Type type) {
        Set<String> names = new LinkedHashSet<>();
        secretNames(type, "", "", names, new HashSet<>());
        return names;
    }

    private void secretNames(Type type, String prefix, String suffix, Set<String> names, Set<String> seen) {
        Class<?> raw = Types.raw(type);
        if (raw.isArray()) {
            secretNames(type instanceof java.lang.reflect.GenericArrayType generic ? generic.getGenericComponentType()
                    : raw.getComponentType(), "", "", names, seen);
            return;
        }
        if (raw == Optional.class || raw == AtomicReference.class) {
            secretNames(Types.argumentsOf(type, raw)[0], "", "", names, seen);
            return;
        }
        if (raw == Iterable.class || Collection.class.isAssignableFrom(raw)) {
            secretNames(argumentsOf(type, Iterable.class)[0], "", "", names, seen);
            return;
        }
        if (Map.class.isAssignableFrom(raw)) {
            secretNames(argumentsOf(type, Map.class)[1], "", "", names, seen);
            return;
        }
        if (raw.isPrimitive() || raw.isEnum() || isPlatformClass(raw) || JsonValue.class.isAssignableFrom(raw)
                || config.adapters.containsKey(raw) || !seen.add(raw.getName() + '\0' + prefix + '\0' + suffix)) {
            return;
        }
        if (Hierarchy.isBase(raw)) {
            for (Class<?> variant : variants.computeIfAbsent(raw, Hierarchy::variants).values()) {
                if (variant != raw) {
                    secretNames(variant, prefix, suffix, names, seen);
                }
            }
        }
        if (raw.isInterface() || Modifier.isAbstract(raw.getModifiers())) {
            return;
        }
        for (ClassModel.Property property : model(raw).properties) {
            if (property.ignored || property.type == null) {
                continue;
            }
            if (property.secret) {
                names.add(prefix + property.jsonName + suffix);
                for (String alias : property.aliases) {
                    names.add(prefix + alias + suffix);
                }
            } else if (property.unwrapped) {
                secretNames(property.type, prefix + property.unwrapPrefix, property.unwrapSuffix + suffix, names,
                        seen);
            } else {
                secretNames(property.type, "", "", names, seen);
            }
        }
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
        /** Up to this depth a scan of the open containers is cheaper than hashing. */
        private static final int SCAN_DEPTH = 16;

        final JsonWriter out;
        /** The containers being written, outermost first. */
        private Object[] stack = new Object[SCAN_DEPTH];
        private int depth;
        /** The same containers, once there are too many to scan. */
        private IdentityHashMap<Object, Boolean> open;

        Writing(JsonWriter out) {
            this.out = out;
        }

        void enter(Object value) {
            boolean seen;
            if (open != null) {
                seen = open.put(value, Boolean.TRUE) != null;
            } else {
                seen = false;
                for (int i = 0; i < depth; i++) {
                    if (stack[i] == value) {
                        seen = true;
                        break;
                    }
                }
            }
            if (seen) {
                throw new JsonBindException("cycle detected: a " + value.getClass().getName() + " contains itself "
                        + "(use @JsonIgnore on the back reference)");
            }
            if (depth == stack.length) {
                if (depth >= io.github.b077as.json.Limits.HARD_MAX_DEPTH) {
                    throw new JsonBindException("the object graph is too deep");
                }
                stack = java.util.Arrays.copyOf(stack,
                        Math.min(depth * 2, io.github.b077as.json.Limits.HARD_MAX_DEPTH));
            }
            stack[depth++] = value;
            if (open == null && depth > SCAN_DEPTH) {
                open = new IdentityHashMap<>();
                for (int i = 0; i < depth; i++) {
                    open.put(stack[i], Boolean.TRUE);
                }
            }
        }

        void exit(Object value) {
            stack[--depth] = null;
            if (open != null) {
                open.remove(value);
            }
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
        switch (writeKindOf(type)) {
            case JSON -> out.value((JsonValue) value);
            case TEXT -> out.value(value.toString());
            case BOOLEAN -> out.value(Boolean.parseBoolean(value.toString()));
            case NUMBER -> writeNumber((Number) value, format, writing);
            case ENUM -> writeEnum((Enum<?>) value, out);
            case BYTES -> out.value(Base64.getEncoder().encodeToString((byte[]) value));
            case CHARS -> out.value(new String((char[]) value));
            case ARRAY -> {
                writing.enter(value);
                out.beginArray();
                int length = Array.getLength(value);
                for (int i = 0; i < length; i++) {
                    write(Array.get(value, i), format, writing);
                }
                out.endArray();
                writing.exit(value);
            }
            case OPTIONAL -> write(((Optional<?>) value).orElse(null), format, writing);
            case OPTIONAL_INT -> {
                OptionalInt optional = (OptionalInt) value;
                write(optional.isPresent() ? optional.getAsInt() : null, format, writing);
            }
            case OPTIONAL_LONG -> {
                OptionalLong optional = (OptionalLong) value;
                write(optional.isPresent() ? optional.getAsLong() : null, format, writing);
            }
            case OPTIONAL_DOUBLE -> {
                OptionalDouble optional = (OptionalDouble) value;
                write(optional.isPresent() ? optional.getAsDouble() : null, format, writing);
            }
            case DATE -> out.value(DateCodec.write(value, format, config));
            case MAP -> writeMap((Map<?, ?>) value, format, writing);
            case ZONE -> out.value(((ZoneId) value).getId());
            case LOCALE -> out.value(((Locale) value).toLanguageTag());
            case ADDRESS -> out.value(((InetAddress) value).getHostAddress());
            case REFERENCE -> {
                writing.enter(value);
                write(((AtomicReference<?>) value).get(), format, writing);
                writing.exit(value);
            }
            case ITERABLE -> {
                writing.enter(value);
                out.beginArray();
                for (Object item : (Iterable<?>) value) {
                    write(item, format, writing);
                }
                out.endArray();
                writing.exit(value);
            }
            case ITERATOR -> {
                Iterator<?> iterator = (Iterator<?>) value;
                out.beginArray();
                while (iterator.hasNext()) {
                    write(iterator.next(), format, writing);
                }
                out.endArray();
            }
            case STREAM -> {
                try (Stream<?> stream = (Stream<?>) value) {
                    write(stream.iterator(), format, writing);
                }
            }
            case THROWABLE -> throw new JsonBindException(
                    "refusing to serialize a Throwable (it would expose stack traces)");
            case REFUSED -> throw new JsonBindException("cannot serialize " + type.getName()
                    + "; register a JsonAdapter for it");
            case BEAN -> writeBean(value, format, writing);
        }
    }

    /** How a value is written, decided by its class alone. Adapters are looked up before this. */
    private enum WriteKind {
        JSON, TEXT, BOOLEAN, NUMBER, ENUM, BYTES, CHARS, ARRAY, OPTIONAL, OPTIONAL_INT, OPTIONAL_LONG, OPTIONAL_DOUBLE,
        DATE, MAP, ZONE, LOCALE, ADDRESS, REFERENCE, ITERABLE, ITERATOR, STREAM, THROWABLE, REFUSED, BEAN
    }

    /** The most common final classes are answered without the cache lookup; the answers are the same. */
    private static WriteKind writeKindOf(Class<?> type) {
        if (type == String.class) {
            return WriteKind.TEXT;
        }
        if (type == Integer.class || type == Long.class || type == Double.class) {
            return WriteKind.NUMBER;
        }
        if (type == Boolean.class) {
            return WriteKind.BOOLEAN;
        }
        return WRITE_KINDS.get(type);
    }

    /** Decided once per class; the order of the tests is the order of precedence. */
    private static final ClassValue<WriteKind> WRITE_KINDS = new ClassValue<>() {
        @Override
        protected WriteKind computeValue(Class<?> type) {
            return writeKind(type);
        }
    };

    private static WriteKind writeKind(Class<?> type) {
        if (JsonValue.class.isAssignableFrom(type)) {
            return WriteKind.JSON;
        }
        if (CharSequence.class.isAssignableFrom(type) || type == Character.class) {
            return WriteKind.TEXT;
        }
        if (type == Boolean.class || AtomicBoolean.class.isAssignableFrom(type)) {
            return WriteKind.BOOLEAN;
        }
        if (Number.class.isAssignableFrom(type)) {
            return WriteKind.NUMBER;
        }
        if (Enum.class.isAssignableFrom(type)) {
            return WriteKind.ENUM;
        }
        if (type == byte[].class) {
            return WriteKind.BYTES;
        }
        if (type == char[].class) {
            return WriteKind.CHARS;
        }
        if (type.isArray()) {
            return WriteKind.ARRAY;
        }
        if (type == Optional.class) {
            return WriteKind.OPTIONAL;
        }
        if (type == OptionalInt.class) {
            return WriteKind.OPTIONAL_INT;
        }
        if (type == OptionalLong.class) {
            return WriteKind.OPTIONAL_LONG;
        }
        if (type == OptionalDouble.class) {
            return WriteKind.OPTIONAL_DOUBLE;
        }
        if (DateCodec.handles(type)) {
            return WriteKind.DATE;
        }
        if (Map.class.isAssignableFrom(type)) {
            return WriteKind.MAP;
        }
        // Path is also Iterable (of itself), so this must come before the collection test.
        for (Class<?> text : new Class<?>[] {Path.class, File.class, UUID.class, URI.class, URL.class, Currency.class,
            Charset.class, Pattern.class}) {
            if (text.isAssignableFrom(type)) {
                return WriteKind.TEXT;
            }
        }
        if (ZoneId.class.isAssignableFrom(type)) {
            return WriteKind.ZONE;
        }
        if (Locale.class.isAssignableFrom(type)) {
            return WriteKind.LOCALE;
        }
        if (InetAddress.class.isAssignableFrom(type)) {
            return WriteKind.ADDRESS;
        }
        if (AtomicReference.class.isAssignableFrom(type)) {
            return WriteKind.REFERENCE;
        }
        if (Iterable.class.isAssignableFrom(type)) {
            return WriteKind.ITERABLE;
        }
        if (Iterator.class.isAssignableFrom(type)) {
            return WriteKind.ITERATOR;
        }
        if (Stream.class.isAssignableFrom(type)) {
            return WriteKind.STREAM;
        }
        if (Throwable.class.isAssignableFrom(type)) {
            return WriteKind.THROWABLE;
        }
        if (isPlatformClass(type) || type.isHidden()) {
            return WriteKind.REFUSED;
        }
        return WriteKind.BEAN;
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
        Set<String> used = distinctStringKeys(map) ? null : new HashSet<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            String key = keyText(entry.getKey(), format);
            if (used != null && !used.add(key)) {
                throw new JsonBindException("two map keys are written as the same member name");
            }
            out.name(key);
            write(entry.getValue(), format, writing);
        }
        out.endObject();
        writing.exit(map);
    }

    private static final Class<?> MAP_1 = Map.of("", "").getClass();
    private static final Class<?> MAP_N = Map.of("", "", " ", "").getClass();

    /**
     * Whether the keys of a map are certainly distinct member names: all strings, in a JDK map whose
     * keys are distinct by {@code equals}. Any other map has its names checked one by one.
     */
    private static boolean distinctStringKeys(Map<?, ?> map) {
        Class<?> type = map.getClass();
        boolean byEquals = type == HashMap.class || type == LinkedHashMap.class || type == ConcurrentHashMap.class
                || type == MAP_1 || type == MAP_N
                || type == TreeMap.class && ((TreeMap<?, ?>) map).comparator() == null;
        if (!byEquals) {
            return false;
        }
        for (Object key : map.keySet()) {
            if (!(key instanceof String)) {
                return false;
            }
        }
        return true;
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
                ClassModel.Property own = null;
                for (ClassModel.Property property : model.properties) {
                    if (property.serialized() && !property.unwrapped && property.jsonName.equals(tag)) {
                        own = property;
                    }
                }
                if (own == null) {
                    throw new JsonBindException("an unwrapped member of " + value.getClass().getName()
                            + " clashes with the type discriminator (rename it or use @JsonDiscriminator)");
                }
                if (!membership.name().equals(String.valueOf(own.read(value)))) {
                    throw new JsonBindException("property '" + own.jsonName + "' of "
                            + value.getClass().getName() + " clashes with the type discriminator "
                            + "(rename it or use @JsonDiscriminator)");
                }
            }
        }
        writeProperties(value, model, null, null, writing);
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

    /**
     * Writes the members of {@code value}; with a prefix or suffix (either may be null), as the
     * members of an unwrapped object.
     */
    private void writeProperties(Object value, ClassModel model, String prefix, String suffix, Writing writing) {
        JsonWriter out = writing.out;
        for (ClassModel.Property property : model.written) {
            Object member = property.read(value);
            if (property.unwrapped) {
                if (member != null) {
                    writing.enter(member);
                    writeProperties(member, model(Types.raw(property.type)),
                            prefix == null ? property.unwrapPrefix : prefix + property.unwrapPrefix,
                            suffix == null ? property.unwrapSuffix : property.unwrapSuffix + suffix, writing);
                    writing.exit(member);
                }
                continue;
            }
            Inclusion include = property.include != null ? property.include : model.include;
            if (include != Inclusion.ALWAYS && excluded(member, include, property, model.type)) {
                continue;
            }
            out.name(prefix == null ? property.jsonName : prefix + property.jsonName + suffix);
            if (property.secret) {
                out.value(mask(member, property.keepLast));
            } else {
                write(member, property.format, writing);
            }
        }
    }

    /** The mask, ending with the last {@code keepLast} characters of a string or number that is long enough. */
    private static String mask(Object value, int keepLast) {
        if (value == null) {
            return null;
        }
        if (keepLast > 0 && (value instanceof CharSequence || value instanceof Number)) {
            String text = value.toString();
            if (text.codePointCount(0, text.length()) >= 2 * keepLast) {
                return MASK + text.substring(text.offsetByCodePoints(text.length(), -keepLast));
            }
        }
        return MASK;
    }

    private boolean excluded(Object value, Inclusion include, ClassModel.Property property, Class<?> owner) {
        if (include == Inclusion.NON_DEFAULT && property.defaultJson != null) {
            return java.util.Objects.deepEquals(value, defaultObject(property, owner));
        }
        if (value == null || value instanceof Optional<?> o && o.isEmpty()
                || value instanceof OptionalInt i && i.isEmpty() || value instanceof OptionalLong l && l.isEmpty()
                || value instanceof OptionalDouble d && d.isEmpty() || value == JsonNull.INSTANCE) {
            return true;
        }
        if (include == Inclusion.NON_NULL) {
            return false;
        }
        if (value instanceof CharSequence s && s.length() == 0
                || value instanceof Collection<?> c && c.isEmpty() || value instanceof Map<?, ?> m && m.isEmpty()
                || value.getClass().isArray() && Array.getLength(value) == 0) {
            return true;
        }
        // NON_DEFAULT: a primitive property left out reads back as 0 or false.
        return include == Inclusion.NON_DEFAULT && property.type instanceof Class<?> declared
                && declared.isPrimitive() && (value instanceof Boolean b && !b
                        || value instanceof Character c && c == '\0'
                        || value instanceof Number n && n.doubleValue() == 0 && !negativeZero(n));
    }

    private static boolean negativeZero(Number number) {
        return (number instanceof Double || number instanceof Float)
                && 1 / number.doubleValue() == Double.NEGATIVE_INFINITY;
    }

    // ================================================================== reading

    private static final class Reading {
        final ArrayList<Object> path = new ArrayList<>();
        /** How many @JsonDefault values are being bound inside one another. */
        int defaults;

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
        ReadKind kind = readKindOf(raw);

        if (kind == ReadKind.JSON) {
            if (raw.isInstance(json)) {
                return json;
            }
            if (json.isNull()) {
                return null;
            }
            throw reading.fail("expected " + raw.getSimpleName() + " but found " + kind(json));
        }
        JsonAdapter<?> adapter = config.adapters.isEmpty() ? null : config.adapters.get(raw);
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
        switch (kind) {
            case OPTIONAL -> {
                Type element = Types.argumentsOf(type, Optional.class)[0];
                return json.isNull() ? Optional.empty() : Optional.ofNullable(read(json, element, format, reading));
            }
            case OPTIONAL_INT -> {
                return json.isNull() ? OptionalInt.empty()
                        : OptionalInt.of((Integer) read(json, int.class, format, reading));
            }
            case OPTIONAL_LONG -> {
                return json.isNull() ? OptionalLong.empty()
                        : OptionalLong.of((Long) read(json, long.class, format, reading));
            }
            case OPTIONAL_DOUBLE -> {
                return json.isNull() ? OptionalDouble.empty()
                        : OptionalDouble.of((Double) read(json, double.class, format, reading));
            }
            default -> {
            }
        }
        if (json.isNull()) {
            if (raw.isPrimitive()) {
                throw reading.fail("null cannot be read as " + raw.getName());
            }
            return null;
        }

        switch (kind) {
            case STRING -> {
                if (config.coerceScalars && (json.kind() == JsonValue.Kind.NUMBER
                        || json.kind() == JsonValue.Kind.BOOLEAN)) {
                    return json.toString();
                }
                return text(json, reading);
            }
            case BOOLEAN -> {
                return bool(json, reading);
            }
            case INT -> {
                return number(json, format, reading).intValue();
            }
            case LONG -> {
                return number(json, format, reading).longValue();
            }
            case DOUBLE -> {
                return number(json, format, reading).doubleValue();
            }
            case FLOAT -> {
                JsonNumber number = number(json, format, reading);
                float value = (float) number.doubleValue();
                if (Float.isInfinite(value) && number.isFinite()) {
                    throw reading.fail("number is out of range for a float");
                }
                return value;
            }
            case SHORT -> {
                return (short) bounded(number(json, format, reading), Short.MIN_VALUE, Short.MAX_VALUE, reading);
            }
            case BYTE -> {
                return (byte) bounded(number(json, format, reading), Byte.MIN_VALUE, Byte.MAX_VALUE, reading);
            }
            case CHAR -> {
                String text = text(json, reading);
                if (text.length() != 1) {
                    throw reading.fail("expected a single character");
                }
                return text.charAt(0);
            }
            case ENUM -> {
                return readEnum(json, raw, reading);
            }
            case DATE -> {
                return DateCodec.read(json, raw, format, config);
            }
            case ARRAY -> {
                return readArray(json, type, raw, format, reading);
            }
            case PLAIN -> {
                // Only ever plain JSON types: a declared Comparable never turns into, say, a File.
                Object plain = plain(json);
                if (!raw.isInstance(plain)) {
                    throw reading.fail("a " + kind(json) + " cannot be read as " + raw.getSimpleName());
                }
                return plain;
            }
            case COLLECTION -> {
                return readCollection(json, type, raw, format, reading);
            }
            case MAP -> {
                return readMap(json, type, raw, format, reading);
            }
            case JDK -> {
                return readJdk(json, type, raw, format, reading);
            }
            case SUBTYPE -> {
                return readSubtype(json, type, raw, reading);
            }
            case ABSTRACT -> throw reading.fail("cannot instantiate " + raw.getName()
                    + ": make it sealed, add @JsonSubTypes, or register a JsonAdapter");
            default -> {
                return readBean(unwrap(json, raw), type, raw, reading);
            }
        }
    }

    /** How a declared type is read, decided by its class alone. Adapters are looked up before this. */
    private enum ReadKind {
        JSON, OPTIONAL, OPTIONAL_INT, OPTIONAL_LONG, OPTIONAL_DOUBLE, STRING, BOOLEAN, INT, LONG, DOUBLE, FLOAT, SHORT,
        BYTE, CHAR, ENUM, DATE, ARRAY, PLAIN, COLLECTION, MAP, JDK, SUBTYPE, ABSTRACT, BEAN
    }

    /** The most common classes are answered without the cache lookup; the answers are the same. */
    private static ReadKind readKindOf(Class<?> raw) {
        if (raw == String.class) {
            return ReadKind.STRING;
        }
        if (raw == int.class || raw == Integer.class) {
            return ReadKind.INT;
        }
        if (raw == long.class || raw == Long.class) {
            return ReadKind.LONG;
        }
        if (raw == double.class || raw == Double.class) {
            return ReadKind.DOUBLE;
        }
        if (raw == boolean.class || raw == Boolean.class) {
            return ReadKind.BOOLEAN;
        }
        return READ_KINDS.get(raw);
    }

    /** Decided once per class; the order of the tests is the order of precedence. */
    private static final ClassValue<ReadKind> READ_KINDS = new ClassValue<>() {
        @Override
        protected ReadKind computeValue(Class<?> type) {
            return readKind(type);
        }
    };

    private static ReadKind readKind(Class<?> raw) {
        if (JsonValue.class.isAssignableFrom(raw)) {
            return ReadKind.JSON;
        }
        if (raw == Optional.class) {
            return ReadKind.OPTIONAL;
        }
        if (raw == OptionalInt.class) {
            return ReadKind.OPTIONAL_INT;
        }
        if (raw == OptionalLong.class) {
            return ReadKind.OPTIONAL_LONG;
        }
        if (raw == OptionalDouble.class) {
            return ReadKind.OPTIONAL_DOUBLE;
        }
        if (raw == String.class) {
            return ReadKind.STRING;
        }
        if (raw == boolean.class || raw == Boolean.class) {
            return ReadKind.BOOLEAN;
        }
        if (raw == int.class || raw == Integer.class) {
            return ReadKind.INT;
        }
        if (raw == long.class || raw == Long.class) {
            return ReadKind.LONG;
        }
        if (raw == double.class || raw == Double.class) {
            return ReadKind.DOUBLE;
        }
        if (raw == float.class || raw == Float.class) {
            return ReadKind.FLOAT;
        }
        if (raw == short.class || raw == Short.class) {
            return ReadKind.SHORT;
        }
        if (raw == byte.class || raw == Byte.class) {
            return ReadKind.BYTE;
        }
        if (raw == char.class || raw == Character.class) {
            return ReadKind.CHAR;
        }
        if (raw.isEnum()) {
            return ReadKind.ENUM;
        }
        if (DateCodec.handles(raw)) {
            return ReadKind.DATE;
        }
        if (raw.isArray()) {
            return ReadKind.ARRAY;
        }
        if (raw == Object.class || raw == java.io.Serializable.class || raw == Comparable.class
                || raw == CharSequence.class || raw == Number.class) {
            return ReadKind.PLAIN;
        }
        if (raw == Iterable.class || Collection.class.isAssignableFrom(raw)) {
            return ReadKind.COLLECTION;
        }
        if (Map.class.isAssignableFrom(raw)) {
            return ReadKind.MAP;
        }
        if (isPlatformClass(raw)) {
            return ReadKind.JDK;
        }
        if (Hierarchy.isBase(raw)) {
            return ReadKind.SUBTYPE;
        }
        if (raw.isInterface() || Modifier.isAbstract(raw.getModifiers())) {
            return ReadKind.ABSTRACT;
        }
        return ReadKind.BEAN;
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
            if (number.text().length() <= 18) {
                // At most 18 characters, so certainly a long: no BigInteger needed.
                long value = number.longValue();
                return value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE ? (Number) (int) value : value;
            }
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
        /** The names in lower case, when the mapper accepts any case; null otherwise. */
        Map<String, Enum<?>> folded;
    }

    private EnumModel enumModel(Class<?> type) {
        EnumModel known = enums.get(type);
        if (known != null) {
            return known;
        }
        return enums.computeIfAbsent(type, t -> {
            EnumModel model = buildEnum(t);
            if (config.caseInsensitiveEnums) {
                model.folded = new HashMap<>();
                for (Map.Entry<String, Enum<?>> entry : model.constants.entrySet()) {
                    Enum<?> previous = model.folded.put(entry.getKey().toLowerCase(Locale.ROOT), entry.getValue());
                    if (previous != null && previous != entry.getValue()) {
                        throw new JsonBindException("two constants of " + t.getName()
                                + " differ only in letter case, so they cannot be read in any case");
                    }
                }
            }
            return model;
        });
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
        String text = scalarText(json);
        Enum<?> constant = model.constants.get(text);
        if (constant == null && model.folded != null) {
            constant = model.folded.get(text.toLowerCase(Locale.ROOT));
        }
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

    private static final Map<Class<?>, Object> PRIMITIVE_DEFAULTS = Map.of(boolean.class, false, char.class, '\0',
            byte.class, (byte) 0, short.class, (short) 0, int.class, 0, long.class, 0L, float.class, 0f,
            double.class, 0d);

    private static Object defaultValue(Class<?> type) {
        if (type.isPrimitive()) {
            return PRIMITIVE_DEFAULTS.get(type);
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

    /** The declared type of each property, by index, with the type arguments of {@code type} filled in. */
    private Type[] propertyTypes(Type type, ClassModel model, Map<java.lang.reflect.TypeVariable<?>, Type> variables) {
        return propertyTypes.computeIfAbsent(type, t -> {
            Type[] declared = new Type[model.properties.size()];
            for (ClassModel.Property property : model.properties) {
                declared[property.index] = Types.substitute(property.type, variables);
            }
            return declared;
        });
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
        Type[] declared = null;
        // The members of each unwrapped object, under their own names, by property position.
        JsonObject[] nested = null;
        for (Map.Entry<String, JsonValue> entry : object) {
            String name = entry.getKey();
            ClassModel.Property property = model.byInputName.get(name);
            if (property == null && !model.unwrappedInput.isEmpty()
                    && (property = model.unwrappedInput.get(name)) != null) {
                if (nested == null) {
                    nested = new JsonObject[values.length];
                }
                if (nested[property.index] == null) {
                    nested[property.index] = new JsonObject();
                }
                nested[property.index].put(name.substring(property.unwrapPrefix.length(),
                        name.length() - property.unwrapSuffix.length()), entry.getValue());
                continue;
            }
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
            if (declared == null) {
                declared = propertyTypes(type, model, variables);
            }
            JsonValue value = entry.getValue();
            if (property.defaultOnNull && value.isNull()) {
                enterDefault(reading);
                values[property.index] = read(property.defaultJson, declared[property.index], property.format,
                        reading);
                reading.defaults--;
            } else {
                values[property.index] = read(value, declared[property.index], property.format, reading);
            }
            present[property.index] = true;
            reading.path.remove(reading.path.size() - 1);
        }

        if (nested != null) {
            if (declared == null) {
                declared = propertyTypes(type, model, variables);
            }
            for (ClassModel.Property property : model.unwrapped) {
                if (nested[property.index] != null) {
                    values[property.index] = read(nested[property.index], declared[property.index], null, reading);
                    present[property.index] = true;
                }
            }
        }
        if (!model.defaulted.isEmpty()) {
            for (ClassModel.Property property : model.defaulted) {
                if (!present[property.index]) {
                    if (declared == null) {
                        declared = propertyTypes(type, model, variables);
                    }
                    reading.path.add(property.jsonName);
                    enterDefault(reading);
                    values[property.index] = read(property.defaultJson, declared[property.index], property.format,
                            reading);
                    reading.defaults--;
                    present[property.index] = true;
                    reading.path.remove(reading.path.size() - 1);
                }
            }
        }

        for (ClassModel.Property property : model.properties) {
            if (property.required && property.deserialized() && values[property.index] == null) {
                throw reading.fail("missing required member '" + property.jsonName + "'");
            }
        }
        // Constraints are checked before the object is built. A member that is absent from the input
        // and not passed to a creator keeps what the class gives it, so that is checked afterwards.
        List<ClassModel.Property> afterwards = null;
        if (!model.checked.isEmpty()) {
            for (ClassModel.Property property : model.checked) {
                Object value;
                if (present[property.index]) {
                    value = values[property.index];
                } else if (property.creatorIndex >= 0 && model.creator != null) {
                    value = defaultValue(model.creatorParameterTypes[property.creatorIndex]);
                } else {
                    if (afterwards == null) {
                        afterwards = new ArrayList<>();
                    }
                    afterwards.add(property);
                    continue;
                }
                check(property, value, reading);
            }
        }

        Object instance;
        if (model.creator != null) {
            Class<?>[] parameterTypes = model.creatorParameterTypes;
            Object[] arguments = new Object[parameterTypes.length];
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
        if (afterwards != null) {
            for (ClassModel.Property property : afterwards) {
                if (property.field != null || property.getter != null) {
                    check(property, property.read(instance), reading);
                }
            }
        }
        return instance;
    }

    /** Bounds @JsonDefault values that contain one another, such as a node whose default holds a node. */
    private static void enterDefault(Reading reading) {
        if (++reading.defaults > MAX_DEFAULT_NESTING) {
            throw reading.fail("@JsonDefault values nest more than " + MAX_DEFAULT_NESTING + " deep");
        }
    }

    private static final int MAX_DEFAULT_NESTING = 32;

    private static void check(ClassModel.Property property, Object value, Reading reading) {
        for (Constraint constraint : property.constraints) {
            String violation = constraint.violation(value);
            if (violation != null) {
                reading.path.add(property.jsonName);
                throw reading.fail(violation);
            }
        }
    }
}
