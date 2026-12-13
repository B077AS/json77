package io.github.b077as.json.internal;

import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.annotation.JsonProperty;
import io.github.b077as.json.bind.DateStyle;

import java.lang.reflect.Modifier;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.net.URL;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.util.Calendar;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

/** Derives a JSON Schema from a Java type, from the same model used to read and write it. */
final class SchemaGenerator {

    private final Binder binder;
    private final BindConfig config;
    private final JsonObject definitions = new JsonObject();
    private final Map<Type, String> names = new HashMap<>();

    SchemaGenerator(Binder binder, BindConfig config) {
        this.binder = binder;
        this.config = config;
    }

    JsonObject generate(Type type) {
        JsonObject root = new JsonObject().put("$schema", "https://json-schema.org/draft/2020-12/schema");
        for (var entry : schema(type)) {
            root.put(entry.getKey(), entry.getValue());
        }
        if (!definitions.isEmpty()) {
            root.put("$defs", definitions);
        }
        return root;
    }

    private static JsonObject type(String name) {
        return new JsonObject().put("type", name);
    }

    private static JsonObject format(String format) {
        return type("string").put("format", format);
    }

    private static JsonObject range(long min, long max) {
        return type("integer").put("minimum", min).put("maximum", max);
    }

    private JsonObject schema(Type type) {
        Class<?> raw = Types.raw(type);
        if (config.adapters.containsKey(raw)) {
            return new JsonObject();
        }
        if (raw == boolean.class || raw == Boolean.class) {
            return type("boolean");
        }
        if (raw == byte.class || raw == Byte.class) {
            return range(Byte.MIN_VALUE, Byte.MAX_VALUE);
        }
        if (raw == short.class || raw == Short.class) {
            return range(Short.MIN_VALUE, Short.MAX_VALUE);
        }
        if (raw == int.class || raw == Integer.class || raw == OptionalInt.class) {
            return range(Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
        if (raw == long.class || raw == Long.class || raw == OptionalLong.class) {
            return config.longsAsStrings ? type("string") : range(Long.MIN_VALUE, Long.MAX_VALUE);
        }
        if (raw == BigInteger.class) {
            return type(config.longsAsStrings ? "string" : "integer");
        }
        if (raw == float.class || raw == Float.class || raw == double.class || raw == Double.class
                || raw == BigDecimal.class || raw == OptionalDouble.class || raw == Number.class) {
            return type("number");
        }
        if (raw == char.class || raw == Character.class) {
            return type("string").put("minLength", 1).put("maxLength", 1);
        }
        if (raw == String.class || raw == CharSequence.class || raw == StringBuilder.class || raw == char[].class) {
            return type("string");
        }
        if (raw == byte[].class) {
            return type("string").put("contentEncoding", "base64");
        }
        if (raw.isEnum()) {
            JsonArray values = new JsonArray();
            for (Object constant : raw.getEnumConstants()) {
                values.with(binder.enumValue((Enum<?>) constant));
            }
            return new JsonObject().put("enum", values);
        }
        if (raw == Instant.class || raw == OffsetDateTime.class || raw == ZonedDateTime.class
                || Date.class.isAssignableFrom(raw) && !raw.getName().startsWith("java.sql.D")
                || Calendar.class.isAssignableFrom(raw)) {
            return config.dateStyle == DateStyle.ISO ? format("date-time") : type("number");
        }
        if (raw == LocalDate.class) {
            return format("date");
        }
        if (raw == LocalDateTime.class || raw == LocalTime.class) {
            return type("string");
        }
        if (raw == OffsetTime.class) {
            return format("time");
        }
        if (raw == Duration.class) {
            return format("duration");
        }
        if (DateCodec.handles(raw)) {
            return type("string");
        }
        if (raw == UUID.class) {
            return format("uuid");
        }
        if (raw == URI.class || raw == URL.class) {
            return format("uri");
        }
        if (raw == Optional.class) {
            JsonObject inner = schema(Types.argumentsOf(type, Optional.class)[0]);
            return new JsonObject().put("anyOf", JsonArray.of(inner, type("null")));
        }
        if (raw.isArray()) {
            Type element = type instanceof java.lang.reflect.GenericArrayType a
                    ? a.getGenericComponentType() : raw.getComponentType();
            return type("array").put("items", schema(element));
        }
        if (raw == Iterable.class || Collection.class.isAssignableFrom(raw)) {
            JsonObject result = type("array").put("items", schema(Types.argumentsOf(type, Iterable.class)[0]));
            if (Set.class.isAssignableFrom(raw)) {
                result.put("uniqueItems", true);
            }
            return result;
        }
        if (Map.class.isAssignableFrom(raw)) {
            return type("object").put("additionalProperties", schema(Types.argumentsOf(type, Map.class)[1]));
        }
        if (raw == Object.class || Binder.isPlatformClass(raw)) {
            return new JsonObject();
        }
        return reference(type, raw);
    }

    private JsonObject reference(Type type, Class<?> raw) {
        String name = names.get(type);
        if (name == null) {
            String base = raw.getSimpleName();
            name = base;
            Set<String> used = new HashSet<>(names.values());
            for (int i = 2; used.contains(name); i++) {
                name = base + i;
            }
            names.put(type, name);
            // Registered before it is built, so that recursive types terminate.
            definitions.put(name, new JsonObject());
            definitions.put(name, Hierarchy.isBase(raw) ? polymorphic(type, raw) : object(type, raw, null));
        }
        return new JsonObject().put("$ref", "#/$defs/" + name);
    }

    private JsonObject polymorphic(Type type, Class<?> base) {
        Hierarchy.Tagging tagging = Hierarchy.tagging(base);
        JsonArray alternatives = new JsonArray();
        for (Map.Entry<String, Class<?>> variant : Hierarchy.variants(base).entrySet()) {
            Class<?> subtype = variant.getValue();
            Type resolved = subtype == base ? type : Types.subtypeOf(type, subtype);
            if (tagging.envelope()) {
                JsonObject properties = new JsonObject()
                        .put(tagging.property(), new JsonObject().put("const", variant.getKey()))
                        .put(tagging.content(), object(resolved, subtype, null));
                alternatives.add(type("object").put("properties", properties)
                        .put("required", JsonArray.of(tagging.property())));
            } else {
                alternatives.add(object(resolved, subtype, Map.entry(tagging.property(), variant.getKey())));
            }
        }
        return new JsonObject().put("oneOf", alternatives);
    }

    private JsonObject object(Type type, Class<?> raw, Map.Entry<String, String> tag) {
        if (raw.isInterface() || Modifier.isAbstract(raw.getModifiers())) {
            return type("object");
        }
        ClassModel model = binder.model(raw);
        if (model.asValue != null) {
            return schema(Types.substitute(model.asValue.type, Types.variables(type)));
        }
        JsonObject properties = new JsonObject();
        JsonArray required = new JsonArray();
        if (tag != null) {
            properties.put(tag.getKey(), new JsonObject().put("const", tag.getValue()));
            required.add(tag.getKey());
        }
        members(model, type, "", "", properties, required, tag);
        JsonObject result = type("object").put("properties", properties);
        if (!required.isEmpty()) {
            result.put("required", required);
        }
        if (model.strict && model.extras == null) {
            result.put("additionalProperties", false);
        }
        return result;
    }

    /** The members of one class, under a prefix and suffix when they are unwrapped into another. */
    private void members(ClassModel model, Type type, String prefix, String suffix, JsonObject properties,
                         JsonArray required, Map.Entry<String, String> tag) {
        var variables = Types.variables(type);
        for (ClassModel.Property property : model.properties) {
            if (property.ignored || property.extras || !property.serialized() && !property.deserialized()) {
                continue;
            }
            Type declared = Types.substitute(property.type, variables);
            if (property.unwrapped) {
                members(binder.model(Types.raw(declared)), declared, prefix + property.unwrapPrefix,
                        property.unwrapSuffix + suffix, properties, new JsonArray(), null);
                continue;
            }
            String name = prefix + property.jsonName + suffix;
            JsonObject schema = property.secret ? type("string") : schema(declared);
            if (property.access == JsonProperty.Access.READ_ONLY) {
                schema.put("readOnly", true);
            } else if (property.access == JsonProperty.Access.WRITE_ONLY) {
                schema.put("writeOnly", true);
            }
            if (property.defaultJson != null) {
                schema.put("default", property.defaultJson.deepCopy());
            }
            boolean needed = property.required;
            for (Constraint constraint : property.constraints) {
                needed |= constraint.describe(schema, declared);
            }
            properties.put(name, schema);
            boolean primitive = property.creatorIndex >= 0 && Types.raw(property.type).isPrimitive()
                    && property.defaultJson == null;
            if ((needed || primitive) && (tag == null || !tag.getKey().equals(name))) {
                required.add(name);
            }
        }
    }
}
