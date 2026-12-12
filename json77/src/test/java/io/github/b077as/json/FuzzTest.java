package io.github.b077as.json;

import io.github.b077as.json.internal.Canonical;
import io.github.b077as.json.query.JsonPatch;
import io.github.b077as.json.query.JsonPath;
import io.github.b077as.json.schema.JsonSchema;
import io.github.b077as.json.stream.JsonFramer;
import io.github.b077as.json.stream.JsonLexer;
import io.github.b077as.json.tools.CsvJson;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Randomized testing with fixed seeds. The contract under test: whatever the input, the only thing
 * that ever comes out is a result or a {@link JsonException}.
 */
class FuzzTest {

    private static final int ROUNDS = Integer.getInteger("json77.fuzz.rounds", 20_000);
    private static final String[] ALPHABET = {"{", "}", "[", "]", ":", ",", "\"", "'", "\\", "u", "0", "1", "9", "-",
        "+", ".", "e", "E", "t", "r", "f", "a", "l", "s", "n", "true", "false", "null", "d800", "dc00", " ", "\n",
        "/", "*", "x", "é", "😀", "\ud800", "\u0000", " ", "?", "$", "@", "#", "~", "=", "<", ">", "&", "|", "!",
        "(", ")", "NaN", "Infinity"};

    private static String junk(Random random, int maxPieces) {
        StringBuilder out = new StringBuilder();
        for (int i = random.nextInt(maxPieces); i >= 0; i--) {
            out.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return out.toString();
    }

    private static String mutate(Random random, String text) {
        StringBuilder out = new StringBuilder(text);
        for (int i = random.nextInt(4); i >= 0; i--) {
            int at = out.length() == 0 ? 0 : random.nextInt(out.length());
            switch (random.nextInt(3)) {
                case 0 -> out.insert(at, ALPHABET[random.nextInt(ALPHABET.length)]);
                case 1 -> {
                    if (out.length() > 0) {
                        out.deleteCharAt(at);
                    }
                }
                default -> {
                    if (out.length() > 0) {
                        out.replace(at, at + 1, ALPHABET[random.nextInt(ALPHABET.length)]);
                    }
                }
            }
        }
        return out.toString();
    }

    private static String randomString(Random random) {
        StringBuilder out = new StringBuilder();
        for (int i = random.nextInt(12); i > 0; i--) {
            int codePoint = switch (random.nextInt(5)) {
                case 0 -> random.nextInt(0x20);
                case 1 -> 0x20 + random.nextInt(0x60);
                case 2 -> 0x80 + random.nextInt(0x2100);
                case 3 -> 0x1F300 + random.nextInt(0x200);
                default -> "\"\\/<>!&'".charAt(random.nextInt(8));
            };
            out.appendCodePoint(codePoint);
        }
        return out.toString();
    }

    private static JsonValue randomValue(Random random, int depth) {
        return switch (random.nextInt(depth > 4 ? 5 : 7)) {
            case 0 -> JsonValue.ofNull();
            case 1 -> JsonValue.of(random.nextBoolean());
            case 2 -> JsonValue.of(random.nextLong() >> random.nextInt(64));
            case 3 -> {
                double value = Double.longBitsToDouble(random.nextLong());
                yield Double.isFinite(value) ? JsonValue.of(value)
                        : JsonValue.of(new BigDecimal(random.nextLong()).movePointLeft(random.nextInt(30)));
            }
            case 4 -> JsonValue.of(randomString(random));
            case 5 -> {
                JsonArray array = new JsonArray();
                for (int i = random.nextInt(5); i > 0; i--) {
                    array.add(randomValue(random, depth + 1));
                }
                yield array;
            }
            default -> {
                JsonObject object = new JsonObject();
                for (int i = random.nextInt(5); i > 0; i--) {
                    object.put(randomString(random), randomValue(random, depth + 1));
                }
                yield object;
            }
        };
    }

    /** Everything json77 writes reads back equal, and Jackson reads the same data from it. */
    @Test
    void roundTripsAndAgreesWithJackson() {
        Random random = new Random(1);
        JsonMapper jackson = JsonMapper.shared();
        WriteOptions[] formats = {WriteOptions.compact(), WriteOptions.pretty(), WriteOptions.smart(),
            WriteOptions.compact().withAsciiOnly(true).withHtmlSafe(true)};
        for (int i = 0; i < ROUNDS / 4; i++) {
            JsonValue value = randomValue(random, 0);
            for (WriteOptions format : formats) {
                String text = value.toJson(format);
                assertEquals(value, Json.parse(text), text);
                assertEquals(value, Json.parse(text.getBytes(StandardCharsets.UTF_8)), text);
                // Jackson rounds long decimals to double by default, so compare at that precision.
                assertEquals(viaDouble(value), viaDouble(Json.parse(jackson.writeValueAsString(jackson.readTree(text)))),
                        text);
            }
        }
    }

    /** On damaged input: never anything but JsonException, and never more permissive than Jackson. */
    @Test
    void mutatedDocuments() {
        Random random = new Random(2);
        JsonMapper jackson = JsonMapper.shared();
        int accepted = 0;
        for (int i = 0; i < ROUNDS * 3; i++) {
            String text = mutate(random, randomValue(random, 0).toString());
            JsonValue ours;
            try {
                ours = Json.parse(text);
            } catch (JsonException expected) {
                continue;
            }
            accepted++;
            if (beyondDouble(ours)) {
                continue;
            }
            JsonValue theirs = Json.parse(jackson.writeValueAsString(jackson.readTree(text)));
            // Jackson rounds long decimals to double, so compare through double.
            assertEquals(viaDouble(theirs), viaDouble(ours), text);
        }
        System.out.println("fuzz: " + accepted + " mutated documents were still valid");
    }

    private static boolean beyondDouble(JsonValue value) {
        if (value instanceof JsonNumber number) {
            return Double.isInfinite(Double.parseDouble(number.text()));
        }
        if (value instanceof JsonArray array) {
            return array.stream().anyMatch(FuzzTest::beyondDouble);
        }
        return value instanceof JsonObject object
                && object.asMap().values().stream().anyMatch(FuzzTest::beyondDouble);
    }

    private static JsonValue viaDouble(JsonValue value) {
        if (value instanceof JsonNumber number && !number.isIntegerLiteral()) {
            return JsonValue.of(number.doubleValue());
        }
        if (value instanceof JsonArray array) {
            JsonArray copy = new JsonArray();
            array.forEach(v -> copy.add(viaDouble(v)));
            return copy;
        }
        if (value instanceof JsonObject object) {
            JsonObject copy = new JsonObject();
            object.forEach(e -> copy.put(e.getKey(), viaDouble(e.getValue())));
            return copy;
        }
        return value;
    }

    @Test
    void junkIntoEveryParser() {
        Random random = new Random(3);
        Json77 json5 = Json.builder().syntax(Syntax.JSON5).build();
        Json77 lenient = Json.builder().lenientDates().coerceScalars().build();
        JsonValue document = Json.parse("{\"a\":[1,{\"b\":\"xx\"},null],\"c\":true}");
        for (int i = 0; i < ROUNDS; i++) {
            String text = junk(random, 30);
            byte[] bytes = new byte[random.nextInt(40)];
            random.nextBytes(bytes);
            expectOnlyJsonErrors(text, () -> Json.parse(text));
            expectOnlyJsonErrors(text, () -> json5.parse(text));
            expectOnlyJsonErrors("bytes", () -> Json.parse(bytes));
            expectOnlyJsonErrors(text, () -> JsonLexer.tokenize(text));
            expectOnlyJsonErrors(text, () -> JsonPath.compile("$" + text).select(document));
            expectOnlyJsonErrors(text, () -> JsonPath.compile("$[?" + text + "]").select(document));
            expectOnlyJsonErrors(text, () -> JsonPath.compileLenient(text).select(document));
            expectOnlyJsonErrors(text, () -> JsonPath.compileLenient("$[?@.a =~ " + text + "]").select(document));
            expectOnlyJsonErrors(text, () -> document.at("/" + text));
            expectOnlyJsonErrors(text, () -> json5.template(text));
            expectOnlyJsonErrors(text, () -> CsvJson.fromCsv(text));
            expectOnlyJsonErrors(text, () -> {
                JsonFramer framer = random.nextBoolean() ? JsonFramer.values(Limits.defaults())
                        : JsonFramer.arrayElements(Limits.defaults());
                framer.feed(text);
                framer.finish();
            });
            expectOnlyJsonErrors(text, () -> lenient.read("{\"when\":\"" + text + "\"}", Stamp.class));
        }
    }

    record Stamp(Instant when) {
    }

    enum Kind { A, B }

    sealed interface Part {
    }

    record Leaf(int n) implements Part {
    }

    record Branch(List<Part> parts) implements Part {
    }

    record Everything(int i, Integer boxed, long l, double d, boolean b, String s, char c, Kind kind, List<Leaf> list,
                      Map<Integer, Kind> map, int[] array, Optional<Instant> at, LocalDate on, BigDecimal big,
                      Part part, Object any, java.util.UUID id, java.net.URI uri, byte[] bytes,
                      java.util.Set<Kind> kinds, java.time.Duration duration) {
    }

    /** Valid JSON of the wrong shape must fail cleanly in the binder. */
    @Test
    void randomShapesIntoTheBinder() {
        Random random = new Random(4);
        String[] names = {"i", "boxed", "l", "d", "b", "s", "c", "kind", "list", "map", "array", "at", "on", "big",
            "part", "any", "id", "uri", "bytes", "kinds", "duration", "type", "n", "parts", "1"};
        Json77 lenient = Json.builder().lenientDates().coerceScalars().build();
        for (int i = 0; i < ROUNDS; i++) {
            JsonObject object = new JsonObject();
            for (int k = random.nextInt(6); k >= 0; k--) {
                object.put(names[random.nextInt(names.length)], shaped(random, names, 0));
            }
            String text = object.toString();
            expectOnlyJsonErrors(text, () -> Json.read(text, Everything.class));
            expectOnlyJsonErrors(text, () -> lenient.read(text, Everything.class));
        }
    }

    private static JsonValue shaped(Random random, String[] names, int depth) {
        return switch (random.nextInt(depth > 3 ? 7 : 9)) {
            case 0 -> JsonValue.ofNull();
            case 1 -> JsonValue.of(random.nextBoolean());
            case 2 -> JsonValue.of(random.nextInt(5) - 2);
            case 3 -> Json.parse(random.nextBoolean() ? "1e400" : "99999999999999999999999.5");
            case 4 -> JsonValue.of(randomString(random));
            case 5 -> JsonValue.of(new String[] {"A", "1", "2026-01-01", "Leaf", "Branch", "PT1S", "-1"}
                    [random.nextInt(7)]);
            case 6 -> Json.parse("[]");
            case 7 -> Json.arr(shaped(random, names, depth + 1), shaped(random, names, depth + 1));
            default -> {
                JsonObject object = new JsonObject();
                for (int k = random.nextInt(4); k >= 0; k--) {
                    object.put(names[random.nextInt(names.length)], shaped(random, names, depth + 1));
                }
                yield object;
            }
        };
    }

    @Test
    void randomSchemasPatchesAndDiffs() {
        Random random = new Random(5);
        String[] keywords = {"type", "enum", "const", "properties", "items", "prefixItems", "required", "allOf",
            "anyOf", "oneOf", "not", "$ref", "$id", "$defs", "pattern", "minimum", "maxLength", "uniqueItems",
            "contains", "if", "then", "unevaluatedProperties", "additionalProperties", "multipleOf", "format",
            "$anchor", "dependentRequired", "patternProperties", "dependencies", "additionalItems",
            "exclusiveMinimum", "$schema", "id"};
        for (int i = 0; i < ROUNDS / 2; i++) {
            JsonObject schema = new JsonObject();
            for (int k = random.nextInt(4); k >= 0; k--) {
                schema.put(keywords[random.nextInt(keywords.length)], shaped(random, keywords, 0));
            }
            JsonValue instance = randomValue(random, 2);
            expectOnlyJsonErrors(schema.toString(), () -> JsonSchema.compile(schema).validate(instance));
            expectOnlyJsonErrors(schema.toString(),
                    () -> JsonSchema.builder().olderDrafts().build(schema).validate(instance));

            JsonValue from = randomValue(random, 0);
            JsonValue to = randomValue(random, 0);
            assertEquals(to, JsonPatch.apply(from, JsonPatch.diff(from, to)), from + " -> " + to);
            List<JsonValue> operations = new ArrayList<>();
            for (int k = random.nextInt(4); k >= 0; k--) {
                operations.add(Json.obj(
                        "op", new String[] {"add", "remove", "replace", "move", "copy", "test"}[random.nextInt(6)],
                        "path", "/" + junk(random, 3), "from", "/" + junk(random, 3), "value", 1));
            }
            expectOnlyJsonErrors(operations.toString(), () -> JsonPatch.apply(from, Json.arr(operations.toArray())));
        }
    }

    @io.github.b077as.json.annotation.JsonDiscriminator(content = "payload")
    sealed interface Message {
    }

    record Say(String s, List<Message> more) implements Message {
    }

    record Halt() implements Message {
    }

    @Test
    void randomEnvelopes() {
        Random random = new Random(7);
        String[] names = {"type", "payload", "s", "more", "Say", "Halt"};
        for (int i = 0; i < ROUNDS; i++) {
            JsonObject envelope = new JsonObject();
            for (int k = random.nextInt(4); k >= 0; k--) {
                envelope.put(names[random.nextInt(names.length)], random.nextBoolean()
                        ? JsonValue.of(names[4 + random.nextInt(2)]) : shaped(random, names, 0));
            }
            String text = envelope.toString();
            expectOnlyJsonErrors(text, () -> Json.read(text, Message.class));
            expectOnlyJsonErrors(text, () -> Json.read(text, Say.class));
        }
    }

    /** Our shortest-double algorithm against the JDK's (shortest since Java 19). */
    @Test
    void canonicalNumbersMatchTheJdk() {
        if (Runtime.version().feature() < 19) {
            return;
        }
        Random random = new Random(6);
        for (int i = 0; i < ROUNDS; i++) {
            double value = Double.longBitsToDouble(random.nextLong());
            if (!Double.isFinite(value)) {
                continue;
            }
            BigDecimal ours = new BigDecimal(Canonical.format(value));
            BigDecimal jdk = new BigDecimal(Double.toString(value));
            assertEquals(value, ours.doubleValue());
            // The JDK always prints two digits, even where one is enough.
            int digits = Math.max(2, jdk.stripTrailingZeros().precision());
            assertEquals(true, ours.stripTrailingZeros().precision() <= digits, value + " gave " + ours);
        }
    }

    private static void expectOnlyJsonErrors(String input, Runnable action) {
        try {
            action.run();
        } catch (JsonException expected) {
            // the contract
        } catch (Throwable other) {
            throw new AssertionError("unexpected " + other.getClass().getName() + " for input: " + input, other);
        }
    }
}
