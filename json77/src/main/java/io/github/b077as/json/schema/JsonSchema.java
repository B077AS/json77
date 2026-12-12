package io.github.b077as.json.schema;

import io.github.b077as.json.Json;
import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonBool;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonLimitException;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonString;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.internal.Canonical;
import io.github.b077as.json.internal.Regex;
import io.github.b077as.json.query.JsonPointer;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * JSON Schema validation (draft 2020-12).
 *
 * <p>Supported: all applicator, validation and unevaluated keywords, {@code $ref}, {@code $defs},
 * {@code $id} and {@code $anchor}. Not supported: {@code $dynamicRef} and the older-draft forms;
 * a schema using them is rejected when compiled instead of being silently under-validated. Schemas
 * are never fetched over the network: register them with {@link Builder#resource}.
 *
 * <pre>{@code
 * JsonSchema schema = JsonSchema.compile(text);
 * List<JsonSchema.Violation> problems = schema.validate(document);
 * }</pre>
 *
 * Instances are immutable and thread safe.
 */
public final class JsonSchema {

    private static final String DEFAULT_BASE = "json77:/schema";
    private static final int MAX_DEPTH = 600;
    private static final long MAX_STEPS = 2_000_000;
    private static final int MAX_VIOLATIONS = 100;

    private static final Set<String> UNSUPPORTED = Set.of("$dynamicRef", "$dynamicAnchor", "$recursiveRef",
            "$recursiveAnchor", "dependencies", "additionalItems");
    private static final Set<String> SINGLE = Set.of("additionalProperties", "propertyNames", "items", "contains",
            "not", "if", "then", "else", "unevaluatedItems", "unevaluatedProperties", "contentSchema");
    private static final Set<String> LISTS = Set.of("allOf", "anyOf", "oneOf", "prefixItems");
    private static final Set<String> MAPS = Set.of("properties", "patternProperties", "$defs", "definitions",
            "dependentSchemas");
    private static final Set<String> OTHER = Set.of("$schema", "$id", "$anchor", "$ref", "$comment",
            "$vocabulary", "type", "enum", "const", "multipleOf", "maximum", "exclusiveMaximum", "minimum",
            "exclusiveMinimum", "maxLength", "minLength", "pattern", "maxItems", "minItems", "uniqueItems",
            "maxContains", "minContains", "maxProperties", "minProperties", "required", "dependentRequired",
            "format", "title", "description", "default", "examples", "readOnly", "writeOnly", "deprecated",
            "contentEncoding", "contentMediaType");

    /** One reason the document does not match. Contains paths and keywords, never values. */
    public record Violation(String instancePath, String keyword, String message) {
        @Override
        public String toString() {
            return (instancePath.isEmpty() ? "(document)" : instancePath) + ": " + message;
        }
    }

    private final JsonValue root;
    private final boolean assertFormats;
    private final boolean older;
    private final IdentityHashMap<JsonObject, JsonValue> references = new IdentityHashMap<>();
    private final Map<String, Pattern> patterns = new HashMap<>();

    private JsonSchema(Builder builder, JsonValue schema) {
        this.root = schema.deepCopy();
        this.assertFormats = builder.assertFormats;
        this.older = builder.olderDrafts || declaresOlderDraft(root);
        new Compiler(builder.strictKeywords, builder.resources).compile(root);
    }

    public static JsonSchema compile(String schema) {
        return builder().build(Json.parse(schema));
    }

    public static JsonSchema compile(JsonValue schema) {
        return builder().build(schema);
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final Map<String, JsonValue> resources = new LinkedHashMap<>();
        private boolean assertFormats;
        private boolean strictKeywords;
        private boolean olderDrafts;

        private Builder() {
        }

        /** Makes a schema available to {@code $ref} under this URI. */
        public Builder resource(String uri, JsonValue schema) {
            resources.put(uri, schema.deepCopy());
            return this;
        }

        /** Treat {@code format} as a constraint, not just an annotation. */
        public Builder assertFormats() {
            assertFormats = true;
            return this;
        }

        /** Reject unknown keywords, which catches typos such as {@code requried}. */
        public Builder strictKeywords() {
            strictKeywords = true;
            return this;
        }

        /**
         * Accept the forms of drafts 4, 6 and 7: {@code items} as an array with
         * {@code additionalItems}, {@code dependencies}, boolean {@code exclusiveMinimum} and
         * {@code exclusiveMaximum}, and {@code $ref} hiding its neighbours. This happens by itself for
         * a schema whose {@code $schema} names one of those drafts.
         */
        public Builder olderDrafts() {
            olderDrafts = true;
            return this;
        }

        public JsonSchema build(JsonValue schema) {
            return new JsonSchema(this, schema);
        }
    }

    private static boolean declaresOlderDraft(JsonValue schema) {
        return schema instanceof JsonObject object && object.opt("$schema").orElse(null) instanceof JsonString uri
                && (uri.value().contains("draft-04") || uri.value().contains("draft-06")
                || uri.value().contains("draft-07"));
    }

    // ------------------------------------------------------------------ compile

    private final class Compiler {
        private final boolean strictKeywords;
        private final Map<String, JsonValue> external;
        private final Map<String, JsonValue> resources = new HashMap<>();
        private final Map<String, JsonValue> anchors = new HashMap<>();
        private final IdentityHashMap<JsonObject, String> bases = new IdentityHashMap<>();
        private final List<JsonObject> withReference = new ArrayList<>();

        Compiler(boolean strictKeywords, Map<String, JsonValue> external) {
            this.strictKeywords = strictKeywords;
            this.external = external;
        }

        void compile(JsonValue schema) {
            resources.put(DEFAULT_BASE, schema);
            walk(schema, DEFAULT_BASE, 0);
            external.forEach((uri, resource) -> {
                resources.put(uri, resource);
                walk(resource, uri, 0);
            });
            // The list may grow while we resolve: a pointer can lead to a part not walked yet.
            for (int i = 0; i < withReference.size(); i++) {
                JsonObject node = withReference.get(i);
                references.put(node, resolve(node.getString("$ref"), bases.get(node)));
            }
        }

        private void walk(JsonValue schema, String base, int depth) {
            if (schema.kind() == JsonValue.Kind.BOOLEAN) {
                return;
            }
            if (!(schema instanceof JsonObject object)) {
                throw new JsonException("a schema must be an object or a boolean");
            }
            if (depth > MAX_DEPTH) {
                throw new JsonLimitException("schema is nested too deeply");
            }
            if (bases.containsKey(object)) {
                return;
            }
            // A custom metaschema can switch keywords off, which json77 does not implement.
            if (object.has("$schema") && !object.getString("$schema").contains("://json-schema.org/")) {
                throw new JsonException("unsupported $schema (custom metaschemas are not supported)");
            }
            // Before 2019-09, an id beside $ref is ignored like every other neighbour; draft 4 calls it "id".
            String idKeyword = object.has("$id") || !older ? "$id" : "id";
            if (object.opt(idKeyword).orElse(null) instanceof JsonString id && !(older && object.has("$ref"))) {
                if (older && id.value().startsWith("#")) {
                    anchors.put(base.split("#", 2)[0] + id.value(), object);
                } else {
                    base = join(base, id.value());
                    if (base.endsWith("#")) {
                        base = base.substring(0, base.length() - 1);
                    }
                    resources.put(base, object);
                }
            }
            bases.put(object, base);
            if (object.has("$anchor")) {
                anchors.put(base + "#" + object.getString("$anchor"), object);
            }
            for (Map.Entry<String, JsonValue> entry : object) {
                String keyword = entry.getKey();
                JsonValue value = entry.getValue();
                if (older && keyword.equals("additionalItems")) {
                    walk(value, base, depth + 1);
                } else if (older && keyword.equals("dependencies")) {
                    for (Map.Entry<String, JsonValue> item : value.asObject()) {
                        if (item.getValue() instanceof JsonArray names) {
                            names.forEach(JsonValue::asString);
                        } else {
                            walk(item.getValue(), base, depth + 1);
                        }
                    }
                } else if (older && keyword.equals("items") && value instanceof JsonArray tuple) {
                    for (JsonValue item : tuple) {
                        walk(item, base, depth + 1);
                    }
                } else if (older && keyword.startsWith("exclusive") && value.kind() == JsonValue.Kind.BOOLEAN) {
                    // draft 4: a flag on minimum or maximum
                    continue;
                } else if (UNSUPPORTED.contains(keyword)) {
                    throw new JsonException("unsupported schema keyword " + keyword
                            + (keyword.startsWith("$") ? "" : " (an older draft: see olderDrafts())"));
                } else if (SINGLE.contains(keyword)) {
                    if (value.kind() == JsonValue.Kind.ARRAY) {
                        throw new JsonException("'" + keyword + "' as an array is an older draft; use prefixItems "
                                + "or olderDrafts()");
                    }
                    walk(value, base, depth + 1);
                } else if (LISTS.contains(keyword)) {
                    for (JsonValue item : value.asArray()) {
                        walk(item, base, depth + 1);
                    }
                } else if (MAPS.contains(keyword)) {
                    for (Map.Entry<String, JsonValue> item : value.asObject()) {
                        if (keyword.equals("patternProperties")) {
                            pattern(item.getKey());
                        }
                        walk(item.getValue(), base, depth + 1);
                    }
                } else if (!OTHER.contains(keyword)) {
                    if (strictKeywords) {
                        throw new JsonException("unknown schema keyword (check for typos)");
                    }
                } else {
                    check(keyword, value);
                }
            }
            if (object.has("$ref")) {
                withReference.add(object);
            }
        }

        /** Fail at compile time, not in the middle of validating a request. */
        private void check(String keyword, JsonValue value) {
            switch (keyword) {
                case "maximum", "minimum", "exclusiveMaximum", "exclusiveMinimum" -> value.asNumber();
                case "multipleOf" -> {
                    if (value.asBigDecimal().signum() <= 0) {
                        throw new JsonException("multipleOf must be positive");
                    }
                }
                case "maxLength", "minLength", "maxItems", "minItems", "maxContains", "minContains",
                     "maxProperties", "minProperties" -> {
                    if (value.asBigDecimal().signum() < 0) {
                        throw new JsonException(keyword + " must not be negative");
                    }
                }
                case "required" -> value.asArray().forEach(JsonValue::asString);
                case "dependentRequired" -> value.asObject().forEach(
                        e -> e.getValue().asArray().forEach(JsonValue::asString));
                case "enum" -> value.asArray();
                case "pattern" -> pattern(value.asString());
                case "type" -> {
                    Iterable<JsonValue> types = value instanceof JsonArray array ? array : List.of(value);
                    for (JsonValue type : types) {
                        if (!List.of("null", "boolean", "object", "array", "number", "string", "integer")
                                .contains(type.asString())) {
                            throw new JsonException("unknown type name in schema");
                        }
                    }
                }
                default -> {
                }
            }
        }

        private void pattern(String source) {
            patterns.computeIfAbsent(source, Regex::ecma);
        }

        private String join(String base, String reference) {
            if (reference.startsWith("#")) {
                int hash = base.indexOf('#');
                return (hash < 0 ? base : base.substring(0, hash)) + reference;
            }
            try {
                // java.net.URI follows the old RFC 2396 for a query-only reference.
                if (reference.startsWith("?")) {
                    return base.split("[?#]", 2)[0] + reference;
                }
                return new URI(base).resolve(new URI(reference)).toString();
            } catch (URISyntaxException e) {
                throw new JsonException("invalid URI in $id or $ref");
            }
        }

        private JsonValue resolve(String reference, String base) {
            String uri = join(base, reference);
            int hash = uri.indexOf('#');
            String document = hash < 0 ? uri : uri.substring(0, hash);
            String fragment = hash < 0 ? "" : uri.substring(hash + 1);
            JsonValue resource = resources.get(document);
            if (resource == null) {
                throw new JsonException("unresolved $ref (register the schema with resource(); "
                        + "json77 never downloads schemas)");
            }
            JsonValue target;
            if (fragment.isEmpty()) {
                target = resource;
            } else if (fragment.startsWith("/")) {
                String pointer = URLDecoder.decode(fragment.replace("+", "%2B"), StandardCharsets.UTF_8);
                target = JsonPointer.parse(pointer).find(resource).orElse(null);
                if (target != null) {
                    walk(target, document, 0);
                }
            } else {
                target = anchors.get(document + "#" + fragment);
            }
            if (target == null) {
                throw new JsonException("$ref points to nothing");
            }
            return target;
        }
    }

    // ------------------------------------------------------------------ validate

    public boolean isValid(JsonValue instance) {
        return validate(instance).isEmpty();
    }

    /** All violations found (at most {@value #MAX_VIOLATIONS}); empty if the document matches. */
    public List<Violation> validate(JsonValue instance) {
        List<Violation> violations = new ArrayList<>();
        new Run().evaluate(root, instance, "", 0, violations, new Evaluated());
        return violations;
    }

    /** What successful subschemas have looked at, for the unevaluated keywords. */
    private static final class Evaluated {
        final Set<String> properties = new HashSet<>();
        final BitSet items = new BitSet();

        void add(Evaluated other) {
            properties.addAll(other.properties);
            items.or(other.items);
        }
    }

    private final class Run {
        private long steps;

        private boolean matches(JsonValue schema, JsonValue value, String at, int depth, Evaluated evaluated) {
            Evaluated own = new Evaluated();
            boolean valid = evaluate(schema, value, at, depth, new ArrayList<>(), own);
            if (valid && evaluated != null) {
                evaluated.add(own);
            }
            return valid;
        }

        private boolean report(List<Violation> violations, String at, String keyword, String message) {
            if (violations.size() < MAX_VIOLATIONS) {
                violations.add(new Violation(at, keyword, message));
            }
            return false;
        }

        boolean evaluate(JsonValue schema, JsonValue value, String at, int depth, List<Violation> violations,
                         Evaluated evaluated) {
            if (depth > MAX_DEPTH) {
                throw new JsonLimitException("schema recursion is too deep (does $ref refer to itself?)");
            }
            if (++steps > MAX_STEPS) {
                throw new JsonLimitException("schema validation exceeded its work budget");
            }
            if (schema.kind() == JsonValue.Kind.BOOLEAN) {
                return schema.asBoolean() || report(violations, at, "false", "nothing is allowed here");
            }
            JsonObject s = schema.asObject();
            int before = violations.size();
            boolean valid = true;
            Evaluated here = new Evaluated();

            if (older && s.has("$ref")) {
                boolean referenced = evaluate(references.get(s), value, at, depth + 1, violations, here);
                if (referenced) {
                    evaluated.add(here);
                }
                return referenced;
            }
            if (s.has("$ref")) {
                valid &= evaluate(references.get(s), value, at, depth + 1, violations, here);
            }
            valid &= general(s, value, at, violations);
            valid &= combinators(s, value, at, depth, violations, here);
            switch (value.kind()) {
                case NUMBER -> valid &= number(s, value.asNumber(), at, violations);
                case STRING -> valid &= string(s, value.asString(), at, violations);
                case ARRAY -> valid &= array(s, value.asArray(), at, depth, violations, here);
                case OBJECT -> valid &= object(s, value.asObject(), at, depth, violations, here);
                default -> {
                }
            }
            if (value instanceof JsonArray array && s.has("unevaluatedItems")) {
                JsonValue rest = s.get("unevaluatedItems");
                for (int i = 0; i < array.size(); i++) {
                    if (!here.items.get(i)) {
                        valid &= evaluate(rest, array.get(i), at + "/" + i, depth + 1, violations, new Evaluated());
                        here.items.set(i);
                    }
                }
            }
            if (value instanceof JsonObject object && s.has("unevaluatedProperties")) {
                JsonValue rest = s.get("unevaluatedProperties");
                for (Map.Entry<String, JsonValue> entry : object) {
                    if (!here.properties.contains(entry.getKey())) {
                        valid &= evaluate(rest, entry.getValue(), at + "/" + JsonPointer.escape(entry.getKey()),
                                depth + 1, violations, new Evaluated());
                        here.properties.add(entry.getKey());
                    }
                }
            }
            valid &= violations.size() == before;
            if (valid) {
                evaluated.add(here);
            }
            return valid;
        }

        private boolean general(JsonObject s, JsonValue value, String at, List<Violation> violations) {
            boolean valid = true;
            if (s.has("type")) {
                JsonValue declared = s.get("type");
                boolean any = false;
                Iterable<JsonValue> types = declared instanceof JsonArray array ? array : List.of(declared);
                for (JsonValue type : types) {
                    any |= isType(value, type.asString());
                }
                if (!any) {
                    valid = report(violations, at, "type", "wrong type");
                }
            }
            if (s.has("const") && !s.get("const").equals(value)) {
                valid = report(violations, at, "const", "not the required value");
            }
            if (s.has("enum") && !s.getArray("enum").asList().contains(value)) {
                valid = report(violations, at, "enum", "not one of the allowed values");
            }
            return valid;
        }

        private boolean combinators(JsonObject s, JsonValue value, String at, int depth, List<Violation> violations,
                                    Evaluated here) {
            boolean valid = true;
            if (s.has("allOf")) {
                for (JsonValue sub : s.getArray("allOf")) {
                    valid &= evaluate(sub, value, at, depth + 1, violations, here);
                }
            }
            if (s.has("anyOf")) {
                boolean any = false;
                for (JsonValue sub : s.getArray("anyOf")) {
                    // Every branch is run: each successful one contributes annotations.
                    any |= matches(sub, value, at, depth + 1, here);
                }
                if (!any) {
                    valid = report(violations, at, "anyOf", "matches none of the alternatives");
                }
            }
            if (s.has("oneOf")) {
                int count = 0;
                for (JsonValue sub : s.getArray("oneOf")) {
                    if (matches(sub, value, at, depth + 1, here)) {
                        count++;
                    }
                }
                if (count != 1) {
                    valid = report(violations, at, "oneOf", "must match exactly one alternative, matches " + count);
                }
            }
            if (s.has("not") && matches(s.get("not"), value, at, depth + 1, null)) {
                valid = report(violations, at, "not", "matches a forbidden schema");
            }
            if (s.has("if")) {
                String branch = matches(s.get("if"), value, at, depth + 1, here) ? "then" : "else";
                if (s.has(branch)) {
                    valid &= evaluate(s.get(branch), value, at, depth + 1, violations, here);
                }
            }
            return valid;
        }

        private boolean number(JsonObject s, JsonNumber number, String at, List<Violation> violations) {
            if (!number.isFinite()) {
                return report(violations, at, "type", "not a JSON number");
            }
            BigDecimal value = number.bigDecimalValue();
            boolean valid = true;
            if (s.has("minimum") && (value.compareTo(s.getBigDecimal("minimum")) < 0
                    || flag(s, "exclusiveMinimum") && value.compareTo(s.getBigDecimal("minimum")) == 0)) {
                valid = report(violations, at, "minimum", "number is too small");
            }
            if (s.has("maximum") && (value.compareTo(s.getBigDecimal("maximum")) > 0
                    || flag(s, "exclusiveMaximum") && value.compareTo(s.getBigDecimal("maximum")) == 0)) {
                valid = report(violations, at, "maximum", "number is too large");
            }
            if (numeric(s, "exclusiveMinimum") && value.compareTo(s.getBigDecimal("exclusiveMinimum")) <= 0) {
                valid = report(violations, at, "exclusiveMinimum", "number is too small");
            }
            if (numeric(s, "exclusiveMaximum") && value.compareTo(s.getBigDecimal("exclusiveMaximum")) >= 0) {
                valid = report(violations, at, "exclusiveMaximum", "number is too large");
            }
            if (s.has("multipleOf") && value.remainder(s.getBigDecimal("multipleOf")).signum() != 0) {
                valid = report(violations, at, "multipleOf", "not a multiple");
            }
            return valid;
        }

        private boolean string(JsonObject s, String value, String at, List<Violation> violations) {
            boolean valid = true;
            if (s.has("minLength") || s.has("maxLength")) {
                int length = value.codePointCount(0, value.length());
                if (below(s, "minLength", length)) {
                    valid = report(violations, at, "minLength", "string is too short");
                }
                if (above(s, "maxLength", length)) {
                    valid = report(violations, at, "maxLength", "string is too long");
                }
            }
            if (s.has("pattern") && !Regex.run(patterns.get(s.getString("pattern")), value, false)) {
                valid = report(violations, at, "pattern", "string does not match the pattern");
            }
            if (assertFormats && s.has("format") && !format(s.getString("format"), value)) {
                valid = report(violations, at, "format", "invalid " + s.getString("format"));
            }
            return valid;
        }

        private boolean array(JsonObject s, JsonArray value, String at, int depth, List<Violation> violations,
                              Evaluated here) {
            boolean valid = true;
            int size = value.size();
            if (below(s, "minItems", size)) {
                valid = report(violations, at, "minItems", "too few items");
            }
            if (above(s, "maxItems", size)) {
                valid = report(violations, at, "maxItems", "too many items");
            }
            if (s.has("uniqueItems") && s.getBoolean("uniqueItems")) {
                // Strings as set keys keep this O(n log n) even for crafted hash collisions.
                Set<String> seen = new HashSet<>();
                for (JsonValue item : value) {
                    if (!seen.add(identity(item))) {
                        valid = report(violations, at, "uniqueItems", "items are not unique");
                        break;
                    }
                }
            }
            int prefix = 0;
            if (s.has("prefixItems")) {
                JsonArray schemas = s.getArray("prefixItems");
                prefix = Math.min(schemas.size(), size);
                for (int i = 0; i < prefix; i++) {
                    valid &= evaluate(schemas.get(i), value.get(i), at + "/" + i, depth + 1, violations,
                            new Evaluated());
                    here.items.set(i);
                }
            }
            JsonValue tuple = older ? s.opt("items").filter(v -> v instanceof JsonArray).orElse(null) : null;
            if (tuple != null) {
                JsonArray schemas = tuple.asArray();
                for (int i = 0; i < size; i++) {
                    JsonValue schema = i < schemas.size() ? schemas.get(i)
                            : s.opt("additionalItems").orElse(null);
                    if (schema != null) {
                        valid &= evaluate(schema, value.get(i), at + "/" + i, depth + 1, violations, new Evaluated());
                        here.items.set(i);
                    }
                }
            } else if (s.has("items")) {
                JsonValue schema = s.get("items");
                for (int i = prefix; i < size; i++) {
                    valid &= evaluate(schema, value.get(i), at + "/" + i, depth + 1, violations, new Evaluated());
                    here.items.set(i);
                }
            }
            if (s.has("contains")) {
                int count = 0;
                for (int i = 0; i < size; i++) {
                    if (matches(s.get("contains"), value.get(i), at + "/" + i, depth + 1, null)) {
                        count++;
                        here.items.set(i);
                    }
                }
                if (s.has("minContains") ? below(s, "minContains", count) : count == 0) {
                    valid = report(violations, at, "contains", "too few matching items");
                }
                if (above(s, "maxContains", count)) {
                    valid = report(violations, at, "maxContains", "too many matching items");
                }
            }
            return valid;
        }

        private boolean object(JsonObject s, JsonObject value, String at, int depth, List<Violation> violations,
                               Evaluated here) {
            boolean valid = true;
            if (below(s, "minProperties", value.size())) {
                valid = report(violations, at, "minProperties", "too few members");
            }
            if (above(s, "maxProperties", value.size())) {
                valid = report(violations, at, "maxProperties", "too many members");
            }
            if (s.has("required")) {
                for (JsonValue name : s.getArray("required")) {
                    if (!value.has(name.asString())) {
                        valid = report(violations, at, "required", "missing member '" + name.asString() + "'");
                    }
                }
            }
            if (s.has("dependentRequired")) {
                for (Map.Entry<String, JsonValue> entry : s.getObject("dependentRequired")) {
                    if (!value.has(entry.getKey())) {
                        continue;
                    }
                    for (JsonValue name : entry.getValue().asArray()) {
                        if (!value.has(name.asString())) {
                            valid = report(violations, at, "dependentRequired",
                                    "missing member '" + name.asString() + "'");
                        }
                    }
                }
            }
            if (older && s.has("dependencies")) {
                for (Map.Entry<String, JsonValue> entry : s.getObject("dependencies")) {
                    if (!value.has(entry.getKey())) {
                        continue;
                    }
                    if (entry.getValue() instanceof JsonArray names) {
                        for (JsonValue name : names) {
                            if (!value.has(name.asString())) {
                                valid = report(violations, at, "dependencies",
                                        "missing member '" + name.asString() + "'");
                            }
                        }
                    } else {
                        valid &= evaluate(entry.getValue(), value, at, depth + 1, violations, here);
                    }
                }
            }
            if (s.has("dependentSchemas")) {
                for (Map.Entry<String, JsonValue> entry : s.getObject("dependentSchemas")) {
                    if (value.has(entry.getKey())) {
                        valid &= evaluate(entry.getValue(), value, at, depth + 1, violations, here);
                    }
                }
            }
            JsonObject properties = s.has("properties") ? s.getObject("properties") : null;
            JsonObject byPattern = s.has("patternProperties") ? s.getObject("patternProperties") : null;
            JsonValue additional = s.opt("additionalProperties").orElse(null);
            JsonValue propertyNames = s.opt("propertyNames").orElse(null);
            for (Map.Entry<String, JsonValue> entry : value) {
                String name = entry.getKey();
                String child = at + "/" + JsonPointer.escape(name);
                if (propertyNames != null && !matches(propertyNames, new JsonString(name), child, depth + 1, null)) {
                    valid = report(violations, at, "propertyNames", "invalid member name");
                }
                boolean covered = false;
                if (properties != null && properties.has(name)) {
                    covered = true;
                    valid &= evaluate(properties.get(name), entry.getValue(), child, depth + 1, violations,
                            new Evaluated());
                }
                if (byPattern != null) {
                    for (Map.Entry<String, JsonValue> candidate : byPattern) {
                        if (Regex.run(patterns.get(candidate.getKey()), name, false)) {
                            covered = true;
                            valid &= evaluate(candidate.getValue(), entry.getValue(), child, depth + 1, violations,
                                    new Evaluated());
                        }
                    }
                }
                if (!covered && additional != null) {
                    covered = true;
                    valid &= evaluate(additional, entry.getValue(), child, depth + 1, violations, new Evaluated());
                }
                if (covered) {
                    here.properties.add(name);
                }
            }
            return valid;
        }
    }

    private static boolean flag(JsonObject s, String keyword) {
        return s.opt(keyword).orElse(null) == JsonBool.TRUE;
    }

    private static boolean numeric(JsonObject s, String keyword) {
        return s.opt(keyword).orElse(null) instanceof JsonNumber;
    }

    private static boolean below(JsonObject s, String keyword, int actual) {
        return s.has(keyword) && s.getBigDecimal(keyword).compareTo(BigDecimal.valueOf(actual)) > 0;
    }

    private static boolean above(JsonObject s, String keyword, int actual) {
        return s.has(keyword) && s.getBigDecimal(keyword).compareTo(BigDecimal.valueOf(actual)) < 0;
    }

    private static boolean isType(JsonValue value, String type) {
        return switch (type) {
            case "null" -> value.isNull();
            case "boolean" -> value.kind() == JsonValue.Kind.BOOLEAN;
            case "object" -> value.kind() == JsonValue.Kind.OBJECT;
            case "array" -> value.kind() == JsonValue.Kind.ARRAY;
            case "string" -> value.kind() == JsonValue.Kind.STRING;
            case "number" -> value.kind() == JsonValue.Kind.NUMBER && value.asNumber().isFinite();
            case "integer" -> value instanceof JsonNumber n && n.isFinite()
                    && n.bigDecimalValue().stripTrailingZeros().scale() <= 0;
            default -> false;
        };
    }

    /** A string that is equal exactly when the values are equal. */
    private static String identity(JsonValue value) {
        StringBuilder out = new StringBuilder();
        identity(value, out);
        return out.toString();
    }

    private static void identity(JsonValue value, StringBuilder out) {
        if (value instanceof JsonNumber number && number.isFinite()) {
            out.append('n').append(number.bigDecimalValue().stripTrailingZeros());
        } else if (value instanceof JsonArray array) {
            out.append('[');
            for (JsonValue item : array) {
                identity(item, out);
                out.append(',');
            }
            out.append(']');
        } else if (value instanceof JsonObject object) {
            out.append('{');
            object.names().stream().sorted().forEach(name -> {
                out.append(Canonical.write(new JsonString(name))).append(':');
                identity(object.get(name), out);
                out.append(',');
            });
            out.append('}');
        } else {
            out.append(value.toString());
        }
    }

    private static final Pattern UUID_FORMAT =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern IPV4 = Pattern.compile(
            "((25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9][0-9]|[1-9]?[0-9])");
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]{1,64}@[A-Za-z0-9.\\-]{1,253}");

    private static boolean format(String format, String value) {
        if (value.length() > 2048) {
            return false;
        }
        try {
            return switch (format) {
                case "date-time" -> OffsetDateTime.parse(value) != null;
                case "date" -> LocalDate.parse(value) != null;
                case "time" -> OffsetTime.parse(value) != null;
                case "uuid" -> UUID_FORMAT.matcher(value).matches();
                case "ipv4" -> IPV4.matcher(value).matches();
                case "email" -> EMAIL.matcher(value).matches();
                case "uri" -> new URI(value).isAbsolute();
                case "json-pointer" -> JsonPointer.parse(value) != null;
                case "regex" -> Regex.ecma(value) != null;
                default -> true;
            };
        } catch (RuntimeException | URISyntaxException e) {
            return false;
        }
    }
}
