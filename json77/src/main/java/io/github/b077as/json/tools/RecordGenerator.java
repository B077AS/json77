package io.github.b077as.json.tools;

import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonValue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes Java records from a sample document, to save the typing:
 *
 * <pre>{@code
 * String source = RecordGenerator.generate(Json.parse(sample), "com.example", "Order");
 * }</pre>
 *
 * The sample may be untrusted: its member names are only ever emitted as sanitized identifiers or
 * escaped string literals.
 */
public final class RecordGenerator {

    private static final Set<String> RESERVED = Set.of("abstract", "assert", "boolean", "break", "byte", "case",
            "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends",
            "final", "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public", "return", "short",
            "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try",
            "void", "volatile", "while", "true", "false", "null", "_", "clone", "finalize", "getClass", "hashCode",
            "notify", "notifyAll", "toString", "wait");
    private static final Set<String> TAKEN_TYPES = Set.of("String", "Object", "List", "Boolean", "Integer",
            "Long", "Double", "JsonProperty", "BigDecimal", "BigInteger", "var", "record", "yield", "permits",
            "sealed");
    private static final int MAX_DEPTH = 32;

    private final Set<String> typeNames = new LinkedHashSet<>(TAKEN_TYPES);
    private final List<String> nested = new ArrayList<>();
    private boolean usesList;
    private boolean usesProperty;

    private RecordGenerator() {
    }

    public static String generate(JsonValue sample, String packageName, String rootName) {
        for (String part : packageName.split("\\.", -1)) {
            if (!packageName.isEmpty() && !part.matches("[A-Za-z_][A-Za-z0-9_]*")) {
                throw new IllegalArgumentException("invalid package name");
            }
        }
        if (!rootName.matches("[A-Z][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("the record name must be a capitalized identifier");
        }
        List<JsonValue> samples = new ArrayList<>();
        if (sample instanceof JsonArray array) {
            array.forEach(samples::add);
        } else {
            samples.add(sample);
        }
        if (samples.isEmpty() || !samples.stream().allMatch(v -> v instanceof JsonObject)) {
            throw new JsonException("the sample must be an object, or an array of objects");
        }
        RecordGenerator generator = new RecordGenerator();
        generator.typeNames.add(rootName);
        String components = generator.components(samples, 0);
        StringBuilder out = new StringBuilder();
        if (!packageName.isEmpty()) {
            out.append("package ").append(packageName).append(";\n\n");
        }
        if (generator.usesProperty) {
            out.append("import io.github.b077as.json.annotation.JsonProperty;\n");
        }
        if (generator.usesList) {
            out.append("import java.util.List;\n");
        }
        out.append("\npublic record ").append(rootName).append('(').append(components).append(") {\n");
        for (String record : generator.nested) {
            out.append('\n').append(record);
        }
        return out.append("}\n").toString();
    }

    private String components(List<JsonValue> objects, int depth) {
        Map<String, List<JsonValue>> members = new LinkedHashMap<>();
        for (JsonValue object : objects) {
            for (Map.Entry<String, JsonValue> entry : object.asObject()) {
                members.computeIfAbsent(entry.getKey(), k -> new ArrayList<>()).add(entry.getValue());
            }
        }
        Set<String> used = new LinkedHashSet<>();
        List<String> components = new ArrayList<>();
        for (Map.Entry<String, List<JsonValue>> member : members.entrySet()) {
            String base = identifier(member.getKey());
            String name = base;
            for (int i = 2; !used.add(name); i++) {
                name = base + i;
            }
            // Absent in some samples means the type has to allow null.
            boolean optional = member.getValue().size() < objects.size();
            String type = type(member.getValue(), name, optional, depth);
            StringBuilder component = new StringBuilder("\n        ");
            if (!name.equals(member.getKey())) {
                usesProperty = true;
                component.append("@JsonProperty(").append(literal(member.getKey())).append(") ");
            }
            components.add(component.append(type).append(' ').append(name).toString());
        }
        return String.join(",", components);
    }

    private String type(List<JsonValue> samples, String name, boolean nullable, int depth) {
        List<JsonValue> present = samples.stream().filter(v -> !v.isNull()).toList();
        boolean boxed = nullable || present.size() < samples.size();
        if (present.isEmpty() || depth > MAX_DEPTH) {
            return "Object";
        }
        JsonValue.Kind kind = present.get(0).kind();
        if (present.stream().anyMatch(v -> v.kind() != kind)) {
            return "Object";
        }
        return switch (kind) {
            case STRING -> "String";
            case BOOLEAN -> boxed ? "Boolean" : "boolean";
            case NUMBER -> number(present, boxed);
            case OBJECT -> {
                String base = typeName(name);
                String typeName = base;
                for (int i = 2; !typeNames.add(typeName); i++) {
                    typeName = base + i;
                }
                String components = components(present, depth + 1);
                nested.add("    public record " + typeName + "(" + components + ") {\n    }\n");
                yield typeName;
            }
            case ARRAY -> {
                usesList = true;
                List<JsonValue> items = new ArrayList<>();
                present.forEach(a -> a.asArray().forEach(items::add));
                String element = items.isEmpty() ? "Object" : type(items, singular(name), true, depth + 1);
                yield "List<" + element + ">";
            }
            default -> "Object";
        };
    }

    private static String number(List<JsonValue> present, boolean boxed) {
        int rank = 0;
        for (JsonValue value : present) {
            JsonNumber number = value.asNumber();
            if (!number.isIntegerLiteral()) {
                rank = Math.max(rank, 3);
            } else {
                int bits = number.bigIntegerValue().bitLength();
                rank = Math.max(rank, bits < 32 ? 0 : bits < 64 ? 1 : 2);
            }
        }
        return switch (rank) {
            case 0 -> boxed ? "Integer" : "int";
            case 1 -> boxed ? "Long" : "long";
            case 2 -> "java.math.BigInteger";
            default -> "java.math.BigDecimal";
        };
    }

    private static String singular(String name) {
        return name.length() > 1 && name.endsWith("s") ? name.substring(0, name.length() - 1) : name + "Item";
    }

    private static String typeName(String name) {
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    /** camelCase ASCII identifier. */
    private static String identifier(String key) {
        StringBuilder out = new StringBuilder();
        boolean upper = false;
        for (int i = 0; i < key.length() && out.length() < 80; i++) {
            char c = key.charAt(i);
            if (c < 128 && (Character.isLetterOrDigit(c) || c == '_')) {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            } else {
                upper = out.length() > 0;
            }
        }
        if (out.length() == 0) {
            out.append("field");
        }
        if (Character.isDigit(out.charAt(0))) {
            out.insert(0, '_');
        }
        String name = out.toString();
        return RESERVED.contains(name) ? name + "Value" : name;
    }

    /**
     * A Java string literal. Line breaks, quotes and backslashes use the short escapes: a unicode
     * escape for them would be decoded before the compiler sees the string, and break out of it.
     */
    private static String literal(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c >= 0x20 && c < 0x7F) {
                        out.append(c);
                    } else {
                        out.append(String.format("\\u%04x", (int) c));
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
