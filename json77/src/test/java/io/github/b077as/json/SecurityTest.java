package io.github.b077as.json;

import io.github.b077as.json.annotation.JsonExtras;
import io.github.b077as.json.annotation.JsonIgnore;
import io.github.b077as.json.annotation.JsonProperty;
import io.github.b077as.json.annotation.JsonSecret;
import io.github.b077as.json.bind.NamingStrategy;
import io.github.b077as.json.query.JsonPatch;
import io.github.b077as.json.query.JsonPath;
import io.github.b077as.json.schema.JsonSchema;
import io.github.b077as.json.stream.JsonFramer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Each block replays a class of real JSON library vulnerability. */
class SecurityTest {

    private static final Duration QUICK = Duration.ofSeconds(5);

    record Holder(Object value) {
    }

    record ComparableHolder(Comparable<?> value) {
    }

    record Anything(Runnable task) {
    }

    record Files(File file) {
    }

    record Paths(Path path) {
    }

    record Regexes(Pattern pattern) {
    }

    record Classes(Class<?> type) {
    }

    record Links(URL url) {
    }

    record Errors(Throwable error) {
    }

    // ------------------------------------------------------------- remote code execution

    /** fastjson autoType, Jackson default typing: class names in input must mean nothing. */
    @Test
    void classNamesInInputAreJustData() {
        for (String payload : List.of(
                "{\"value\":{\"@type\":\"com.sun.rowset.JdbcRowSetImpl\",\"dataSourceName\":\"ldap://evil/x\"}}",
                "{\"value\":[\"org.springframework.context.support.ClassPathXmlApplicationContext\",\"http://evil\"]}",
                "{\"value\":{\"@class\":\"java.lang.ProcessBuilder\",\"command\":[\"calc\"]}}")) {
            Object value = Json.read(payload, Holder.class).value();
            assertTrue(value instanceof Map || value instanceof List, "stayed plain data");
        }
    }

    /** CVE-2026-83557: a declared Comparable must not turn into a File or other class. */
    @Test
    void comparableOnlyHoldsPlainValues() {
        assertEquals("/etc/passwd", Json.read("{\"value\":\"/etc/passwd\"}", ComparableHolder.class).value());
        assertThrows(JsonBindException.class, () -> Json.read("{\"value\":{}}", ComparableHolder.class));
    }

    @Test
    void jdkTypesThatTouchTheSystemAreRefused() {
        assertThrows(JsonBindException.class, () -> Json.read("{\"file\":\"/etc/passwd\"}", Files.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"path\":\"/etc/passwd\"}", Paths.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"pattern\":\"(a+)+\"}", Regexes.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"type\":\"java.lang.Runtime\"}", Classes.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"url\":\"file:///etc/passwd\"}", Links.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"url\":\"jar:file:/x!/y\"}", Links.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"task\":{}}", Anything.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"error\":{}}", Errors.class));
        assertThrows(JsonBindException.class, () -> Json.write(new RuntimeException("x")));
        assertEquals("https://example.com/", Json.read("{\"url\":\"https://example.com/\"}", Links.class)
                .url().toString());
    }

    sealed interface Shape permits Circle, Square {
    }

    record Circle(double r) implements Shape {
    }

    record Square(double side) implements Shape {
    }

    record Drawing(List<Shape> shapes) {
    }

    /** CVE-2026-54512 and follow-ups: nested type ids must be restricted like top-level ones. */
    @Test
    void polymorphismIsAClosedSetAtEveryLevel() {
        Drawing drawing = Json.read("{\"shapes\":[{\"type\":\"Circle\",\"r\":1}]}", Drawing.class);
        assertEquals(new Circle(1), drawing.shapes().get(0));
        for (String bad : List.of("java.lang.Runtime", "io.github.b077as.json.SecurityTest$Circle", "Triangle",
                "java.util.ArrayList<java.io.File>", "[Ljava.io.File;")) {
            JsonBindException error = assertThrows(JsonBindException.class,
                    () -> Json.read("{\"shapes\":[{\"type\":\"" + bad + "\"}]}", Drawing.class));
            assertTrue(error.getMessage().contains("must be one of"), error.getMessage());
        }
    }

    // ------------------------------------------------------------- denial of service

    /** CVE-2022-45688, CVE-2023-5072, CVE-2025-52999: deep nesting must not overflow the stack. */
    @Test
    void deepNestingIsALimitNotACrash() {
        for (String open : List.of("[", "{\"a\":")) {
            String bomb = open.repeat(1_000_000);
            assertTimeoutPreemptively(QUICK, () -> {
                assertThrows(JsonLimitException.class, () -> Json.parse(bomb));
                assertThrows(JsonLimitException.class, () -> Json.parse(bomb.getBytes(StandardCharsets.UTF_8)));
                assertThrows(JsonLimitException.class, () -> Json.template(bomb));
            });
        }
        Json.parse("[".repeat(256) + "]".repeat(256));
        assertThrows(JsonLimitException.class, () -> Json.parse("[".repeat(257) + "]".repeat(257)));
    }

    /** Number length and exponent limits (the async parser advisories: one grammar, one limit). */
    @Test
    void hugeNumbersAreRefusedQuickly() {
        String digits = "1".repeat(100_000);
        assertTimeoutPreemptively(QUICK, () -> {
            assertThrows(JsonLimitException.class, () -> Json.parse(digits));
            assertThrows(JsonLimitException.class, () -> Json.parse("1e999999999"));
            assertThrows(JsonLimitException.class, () -> Json.parse("1E-99999999999999999999"));
            assertThrows(JsonException.class, () -> Json.parse("1e400").asDouble());
            assertThrows(JsonException.class, () -> Json.parse("1e10000").asLong());
            for (String element : JsonFramer.values(Limits.defaults()).feed(digits + " ")) {
                assertThrows(JsonLimitException.class, () -> Json.parse(element));
            }
        });
    }

    record Money(java.math.BigDecimal amount, long cents, Duration timeout, Instant at) {
    }

    /** CVE-2026-68497: digits inside a string must be limited like a number token. */
    @Test
    void numbersInsideStringsHaveTheSameLimits() {
        Json77 coercing = Json77.builder().coerceScalars().build();
        String digits = "9".repeat(1_000_000);
        assertTimeoutPreemptively(QUICK, () -> {
            assertThrows(JsonException.class, () -> coercing.read("{\"amount\":\"" + digits + "\"}", Money.class));
            assertThrows(JsonException.class, () -> coercing.read("{\"cents\":\"1e999999999\"}", Money.class));
            assertThrows(JsonException.class, () -> Json.read("{\"timeout\":\"PT" + digits + "S\"}", Money.class));
            assertThrows(JsonException.class, () -> Json.read("{\"at\":\"" + digits + "\"}", Money.class));
        });
    }

    record Numbers(int i, long l, short s, byte b) {
    }

    @Test
    void numbersAreNeverSilentlyTruncated() {
        for (String bad : List.of("{\"i\":1.5}", "{\"i\":2147483648}", "{\"l\":9223372036854775808}",
                "{\"s\":40000}", "{\"b\":128}", "{\"i\":\"1\"}", "{\"i\":true}", "{\"i\":null}")) {
            assertThrows(JsonBindException.class, () -> Json.read(bad, Numbers.class), bad);
        }
        assertEquals(100, Json.read("{\"i\":1e2}", Numbers.class).i());
    }

    @Test
    void collidingKeysStayFast() {
        // "Aa" and "BB" share a hash, so every combination of them collides.
        List<String> keys = new ArrayList<>(List.of("Aa", "BB"));
        for (int round = 0; round < 15; round++) {
            List<String> next = new ArrayList<>(keys.size() * 2);
            for (String key : keys) {
                next.add(key + "Aa");
                next.add(key + "BB");
            }
            keys = next;
        }
        StringBuilder json = new StringBuilder("{");
        for (String key : keys) {
            json.append('"').append(key).append("\":1,");
        }
        json.setCharAt(json.length() - 1, '}');
        assertTimeoutPreemptively(QUICK, () -> assertEquals(65536, Json.parse(json.toString()).asObject().size()));
    }

    @Test
    void documentStringNameAndEntryLimits() {
        Json77 small = Json77.builder().limits(Limits.defaults().withMaxDocumentLength(100)).build();
        assertThrows(JsonLimitException.class, () -> small.parse("\"" + "a".repeat(200) + "\""));
        assertThrows(JsonLimitException.class, () -> small.parse(("\"" + "a".repeat(200) + "\"").getBytes()));
        assertThrows(JsonLimitException.class,
                () -> small.parse(new ByteArrayInputStream(" ".repeat(100_000).getBytes())));
        Json77 strict = Json77.builder().limits(Limits.strict().withMaxStringLength(10).withMaxEntries(3)).build();
        assertThrows(JsonLimitException.class, () -> strict.parse("\"abcdefghijk\""));
        assertThrows(JsonLimitException.class, () -> strict.parse("\"abcde\\nfghijk\""));
        assertThrows(JsonLimitException.class, () -> strict.parse("[1,2,3,4]"));
        assertThrows(JsonLimitException.class, () -> strict.parse("{\"a\":1,\"b\":2,\"c\":3,\"d\":4}"));
        assertThrows(JsonLimitException.class, () -> strict.parse("{\"" + "n".repeat(300) + "\":1}"));
        assertEquals(3, strict.parse("[1,2,3]").asArray().size());
    }

    /** In a stream of documents, limits apply to each document, not to the sum. */
    @Test
    void manyShortLinesDoNotAddUpToTheDocumentLimit() {
        Json77 small = Json77.builder().limits(Limits.defaults().withMaxDocumentLength(100).withMaxValues(10)).build();
        String lines = "{\"a\":1}\n".repeat(10_000);
        assertEquals(10_000, small.parseLines(lines).size());
        assertThrows(JsonLimitException.class, () -> small.parseLines("[\"" + "a".repeat(20_000) + "\"]\n1"));
    }

    /** CVE-2026-89407: no catastrophic backtracking, whether the pattern is ours or the caller's. */
    @Test
    void hostileRegularExpressionsAreCutOff() {
        // The JDK optimizes the textbook (a+)+ case; this one still backtracks without bound.
        JsonSchema schema = JsonSchema.compile("{\"pattern\":\"^(.*,){12}P\"}");
        JsonValue attack = JsonValue.of("a,".repeat(60));
        assertTimeoutPreemptively(Duration.ofSeconds(20),
                () -> assertThrows(JsonLimitException.class, () -> schema.validate(attack)));
        JsonValue data = Json.arr("a".repeat(5000) + "!");
        assertTimeoutPreemptively(Duration.ofSeconds(20), () -> {
            try {
                JsonPath.compile("$[?match(@, '(a|a)*b')]").select(data);
            } catch (JsonLimitException expected) {
                // cut off, which is fine
            }
        });
    }

    @Test
    void patchCopyBombIsCutOff() {
        JsonArray operations = new JsonArray();
        for (int i = 0; i < 60; i++) {
            operations.add(Json.obj("op", "copy", "from", "/a", "path", "/a/-"));
        }
        JsonValue document = Json.parse("{\"a\":[1,2,3]}");
        assertTimeoutPreemptively(QUICK,
                () -> assertThrows(JsonLimitException.class, () -> JsonPatch.apply(document, operations)));
    }

    @Test
    void uniqueItemsStaysFastWithCollidingValues() {
        JsonArray items = new JsonArray();
        String[] blocks = {"Aa", "BB"};
        for (int i = 0; i < 20_000; i++) {
            StringBuilder s = new StringBuilder();
            for (int bit = 0; bit < 15; bit++) {
                s.append(blocks[i >> bit & 1]);
            }
            items.add(s.toString());
        }
        JsonSchema schema = JsonSchema.compile("{\"uniqueItems\":true}");
        assertTimeoutPreemptively(QUICK, () -> assertTrue(schema.isValid(items)));
    }

    @Test
    void recursiveSchemaAndSelfReferenceEndCleanly() {
        JsonSchema loop = JsonSchema.compile("{\"$ref\":\"#\"}");
        assertThrows(JsonLimitException.class, () -> loop.validate(JsonValue.of(1)));
        assertThrows(JsonException.class, () -> JsonSchema.compile("{\"$ref\":\"http://169.254.169.254/x\"}"));
    }

    static final class Node {
        Node next;
    }

    @Test
    void cyclesAreReportedNotOverflowed() {
        Node node = new Node();
        node.next = node;
        assertThrows(JsonBindException.class, () -> Json.write(node));
        JsonObject a = new JsonObject();
        JsonObject b = new JsonObject().put("a", a);
        a.put("b", b);
        assertThrows(JsonException.class, () -> a.toString());
    }

    // ------------------------------------------------------------- parser differentials

    @Test
    void duplicateKeysAreRejectedByDefault() {
        assertThrows(JsonParseException.class, () -> Json.parse("{\"qty\":1,\"qty\":-1}"));
        assertThrows(JsonParseException.class, () -> Json.parse("{\"a\":1,\"\\u0061\":2}"));
        assertThrows(JsonParseException.class, () -> Json.parse("[{\"x\":{\"a\":1,\"a\":1}}]"));
        Json.parse("[{\"a\":1},{\"a\":1}]");
        assertEquals(1, Json77.builder().duplicateKeys(DuplicateKeys.FIRST_WINS).build()
                .parse("{\"q\":1,\"q\":{\"n\":2}}").asObject().getInt("q"));
        assertEquals(2, Json77.builder().duplicateKeys(DuplicateKeys.LAST_WINS).build()
                .parse("{\"q\":1,\"q\":2}").asObject().getInt("q"));
    }

    @Test
    void invalidEncodingIsRejected() {
        byte[][] bad = {
            {'"', (byte) 0xC0, (byte) 0xAF, '"'}, // overlong '/'
            {'"', (byte) 0xED, (byte) 0xA0, (byte) 0x80, '"'}, // encoded surrogate
            {'"', (byte) 0xFF, '"'},
            {'"', (byte) 0xE2, (byte) 0x82, '"'}, // truncated
        };
        for (byte[] bytes : bad) {
            assertThrows(JsonParseException.class, () -> Json.parse(bytes));
        }
        assertThrows(JsonParseException.class, () -> Json.parse("\"\\ud800\""));
        assertThrows(JsonParseException.class, () -> Json.parse("\"\\udc00\""));
        assertThrows(JsonParseException.class, () -> Json.parse("\"\\ud800x\""));
        assertThrows(JsonParseException.class, () -> Json.parse("\"\ud800\""));
        // Non-ASCII digits must not be accepted in escapes.
        assertThrows(JsonParseException.class, () -> Json.parse("\"\\u００４１\""));
    }

    // ------------------------------------------------------------- injection and leaks

    @Test
    void outputCannotBreakOutOfAScriptTag() {
        String out = Json.write(Json.obj("x", "</script><!--<b>"));
        assertFalse(out.contains("</script") || out.contains("<!--"), out);
        assertEquals("</script><!--<b>", Json.parse(out).asObject().getString("x"));
        assertFalse(Json.builder().htmlSafe().build().write("<a>&'").contains("<"));
        assertEquals("\"\\u2028\\u2029\"", Json.write("\u2028\u2029"));
    }

    @Test
    void templateArgumentsCannotChangeTheStructure() {
        JsonValue built = Json.template("{user: ?, role: 'guest'}", "x\", \"role\": \"admin");
        assertEquals("guest", built.asObject().getString("role"));
        assertEquals("x\", \"role\": \"admin", built.asObject().getString("user"));
        assertThrows(JsonException.class, () -> Json.template("{?: 1, a: 2}", "a"));
        assertThrows(JsonException.class, () -> Json.template("[?]"));
        assertThrows(JsonException.class, () -> Json.template("[?]", 1, 2));
    }

    record Login(String user, @JsonSecret String password, int pin) {
    }

    @Test
    void errorMessagesNeverRepeatValues() {
        String secret = "hunter2SECRET";
        for (String bad : List.of(
                "{\"password\":\"" + secret + "\" oops}",
                "{\"password\":" + secret + "}",
                "{\"pin\":\"" + secret + "\"}",
                "{\"user\":\"u\",\"pin\":1,\"at\":\"" + secret + "\"")) {
            JsonException error = assertThrows(JsonException.class, () -> Json.read(bad, Login.class));
            assertFalse(error.getMessage().contains(secret), error.getMessage());
        }
        JsonException date = assertThrows(JsonException.class,
                () -> Json.read("{\"at\":\"" + secret + "\"}", Money.class));
        assertFalse(date.getMessage().contains(secret), date.getMessage());
        assertFalse(Json.write(new Login("u", secret, 1)).contains(secret));
    }

    @Test
    void hostileMemberNamesCannotForgeLogLines() {
        JsonParseException error = assertThrows(JsonParseException.class,
                () -> Json.parse("{\"a\\n2026 ERROR forged\":x}"));
        assertFalse(error.getMessage().contains("\n"), error.getMessage());
    }

    // ------------------------------------------------------------- annotation bypasses

    static final class Account {
        String name;
        @JsonIgnore
        boolean isAdmin;
        boolean verified;

        @JsonIgnore
        public boolean isVerified() {
            return verified;
        }

        public void setVerified(boolean value) {
            verified = value;
        }
    }

    record Grant(String name, @JsonIgnore boolean superUser, @JsonProperty(access = JsonProperty.Access.READ_ONLY)
                 String role) {
    }

    static final class Open {
        @JsonIgnore
        boolean isAdmin;
        @JsonExtras
        Map<String, Object> extra;
    }

    /** GHSA-3pjw, 9fxm, 5jmj: ignore must hold under renames, naming strategies and creators. */
    @Test
    void ignoredPropertiesCannotBeSetByAnyRoute() {
        for (Json77 json : List.of(Json.mapper(), Json.builder().naming(NamingStrategy.SNAKE_CASE).build())) {
            Account account = json.read("{\"name\":\"a\",\"isAdmin\":true,\"is_admin\":true,\"admin\":true,"
                    + "\"verified\":true}", Account.class);
            assertFalse(account.isAdmin);
            assertFalse(account.verified);
            assertFalse(json.write(account).contains("dmin"));

            Grant grant = json.read("{\"name\":\"a\",\"superUser\":true,\"super_user\":true,\"role\":\"root\"}",
                    Grant.class);
            assertFalse(grant.superUser());
            assertNull(grant.role());

            Open open = json.read("{\"isAdmin\":true,\"is_admin\":true,\"other\":1}", Open.class);
            assertFalse(open.isAdmin);
            assertFalse(open.extra.containsKey(json == Json.mapper() ? "isAdmin" : "is_admin"));
        }
    }

    static final class Profile {
        String name;
        transient boolean trusted;
        static String shared = "s";
    }

    @Test
    void transientAndStaticFieldsAreNotBound() {
        Profile profile = Json.read("{\"name\":\"n\",\"trusted\":true,\"shared\":\"changed\"}", Profile.class);
        assertFalse(profile.trusted);
        assertEquals("s", Profile.shared);
    }

    static final class Checked {
        final int amount;

        Checked(int amount) {
            if (amount < 0) {
                throw new IllegalArgumentException("negative");
            }
            this.amount = amount;
        }
    }

    record Positive(int amount) {
        Positive {
            if (amount < 0) {
                throw new IllegalArgumentException("negative");
            }
        }
    }

    /** Gson instantiates with Unsafe when it has to; json77 always runs the constructor. */
    @Test
    void constructorsAndTheirChecksAlwaysRun() {
        assertThrows(JsonBindException.class, () -> Json.read("{\"amount\":-1}", Checked.class));
        JsonBindException error = assertThrows(JsonBindException.class,
                () -> Json.read("{\"amount\":-1}", Positive.class));
        assertInstanceOf(IllegalArgumentException.class, error.getCause());
        assertEquals(5, Json.read("{\"amount\":5}", Checked.class).amount);
    }

    record Guarded(@jakarta.validation.constraints.Pattern(regexp = "(a+)+b") String text) {
    }

    /** A backtracking pattern in a constraint runs on input under the same step budget as JSONPath and Schema. */
    @Test
    void constraintPatternsCannotBeUsedForReDoS() {
        Json77 json = Json.builder().checkConstraints().build();
        String attack = "{\"text\":\"" + "a".repeat(5_000) + "\"}";
        assertTimeoutPreemptively(QUICK,
                () -> assertThrows(JsonException.class, () -> json.read(attack, Guarded.class)));
    }

    record Endless(String name, @io.github.b077as.json.annotation.JsonDefault("{}") Endless next) {
    }

    /** A default that contains itself would recurse forever: it is refused when the class is first used. */
    @Test
    void selfContainingDefaultsAreRefused() {
        assertTimeoutPreemptively(QUICK, () -> assertThrows(JsonBindException.class,
                () -> Json.read("{\"name\":\"n\"}", Endless.class)));
    }
}
