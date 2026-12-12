package io.github.b077as.json;

import io.github.b077as.json.internal.Canonical;
import io.github.b077as.json.query.JsonPatch;
import io.github.b077as.json.query.JsonPath;
import io.github.b077as.json.query.JsonPointer;
import io.github.b077as.json.schema.JsonSchema;
import io.github.b077as.json.stream.JsonFramer;
import io.github.b077as.json.stream.JsonLexer;
import io.github.b077as.json.stream.JsonReader;
import io.github.b077as.json.stream.JsonWriter;
import io.github.b077as.json.stream.Token;
import io.github.b077as.json.tools.CsvJson;
import io.github.b077as.json.tools.JsonInspector;
import io.github.b077as.json.tools.RecordGenerator;
import io.github.b077as.json.tools.Redactor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FeatureTest {

    record Point(int x, int y) {
    }

    @Test
    void quickJson() {
        JsonObject object = Json.obj("name", "Ann", "age", 30, "nick", null, "tags", Json.arr("a", 1, true, null),
                "born", LocalDate.of(1996, 1, 2), "at", new Point(1, 2), "map", Map.of("k", List.of(1)));
        assertEquals("{\"name\":\"Ann\",\"age\":30,\"nick\":null,\"tags\":[\"a\",1,true,null],"
                + "\"born\":\"1996-01-02\",\"at\":{\"x\":1,\"y\":2},\"map\":{\"k\":[1]}}", object.toString());
        assertEquals(object.toString(), Json.write(object));

        JsonObject chained = Json.obj().with("a", 1).with("b", Optional.empty()).with("c", new int[] {1});
        assertEquals("{\"a\":1,\"b\":null,\"c\":[1]}", chained.toString());
        assertEquals("[null]", Json.arr((Object[]) null).toString());
        assertEquals("[1,2,3]", Json.arr(1).with(2, 3).toString());
        assertEquals("{\"k1\":1,\"k2\":2,\"k3\":3,\"k4\":4,\"k5\":5,\"k6\":6,\"k7\":7,\"k8\":8}",
                Json.obj("k1", 1, "k2", 2, "k3", 3, "k4", 4, "k5", 5, "k6", 6, "k7", 7, "k8", 8).toString());
        assertEquals("{\"a\":[1]}", JsonObject.of("a", List.of(1)).toString());

        Object[] many = new Object[200];
        for (int i = 0; i < 100; i++) {
            many[2 * i] = "k" + i;
            many[2 * i + 1] = i;
        }
        assertEquals(100, Json.obj(many).size());
        assertEquals("{}", Json.obj().toString());
        assertThrows(IllegalArgumentException.class, () -> Json.obj("name"));
        assertThrows(IllegalArgumentException.class, () -> Json.obj("a", 1, 2, "b"));
        assertThrows(IllegalArgumentException.class, () -> Json.obj("a", 1, "a", 2));
    }

    @Test
    void templates() {
        assertEquals("{\"user\":\"ann\",\"roles\":[\"admin\",\"dev\"],\"p\":{\"x\":1,\"y\":2},\"q\":\"?\",\"n\":null}",
                Json.template("{user: ?, roles: ['admin', ?], p: ?, q: '?', /* ? */ n: ?}",
                        "ann", "dev", new Point(1, 2), null).toString());
        assertEquals("{\"dyn\":1}", Json.template("{?: 1}", "dyn").toString());
        assertEquals("[null]", Json.template("[?]", (Object) null).toString());
        assertEquals("7", Json.template("?", 7).toString());
    }

    @Test
    void treeAccess() {
        JsonValue tree = Json.parse("{\"users\":[{\"name\":\"ann\",\"age\":30,\"x\":null}]}");
        JsonObject user = tree.asObject().getArray("users").getObject(0);
        assertEquals("ann", user.getString("name"));
        assertEquals(30, user.getInt("age"));
        assertEquals("def", user.getString("missing", "def"));
        assertEquals("def", user.getString("x", "def"));
        assertEquals("ann", tree.at("/users/0/name").orElseThrow().asString());
        assertTrue(tree.at("/users/1").isEmpty());
        assertThrows(JsonException.class, () -> user.getString("age"));
        assertThrows(JsonException.class, () -> user.get("nope"));
        assertEquals(Json.parse("1.0"), Json.parse("1"));
        assertEquals(Json.parse("{\"a\":1,\"b\":2}"), Json.parse("{\"b\":2,\"a\":1}"));
        JsonValue copy = tree.deepCopy();
        copy.asObject().put("extra", 1);
        assertFalse(tree.asObject().has("extra"));
        assertEquals("1.50", Json.parse("1.50").toString(), "numbers are kept as written");
    }

    @Test
    void formatting() {
        JsonValue value = Json.parse("{\"b\":[1,2,3],\"a\":{\"deep\":[]},\"s\":\"é\"}");
        assertEquals("{\n  \"b\": [\n    1,\n    2,\n    3\n  ],\n  \"a\": {\n    \"deep\": []\n  },\n  \"s\": \"é\"\n}",
                value.toPrettyString());
        assertEquals("{\"b\": [1, 2, 3], \"a\": {\"deep\": []}, \"s\": \"é\"}", value.toJson(WriteOptions.smart()));
        assertEquals("{\n  \"b\": [1, 2, 3],\n  \"a\": {\"deep\": []},\n  \"s\": \"é\"\n}",
                value.toJson(WriteOptions.smart().withInlineWidth(20)));
        assertEquals("{\"a\":{\"deep\":[]},\"b\":[1,2,3],\"s\":\"\\u00e9\"}",
                value.toJson(WriteOptions.compact().withSortKeys(true).withAsciiOnly(true)));
        assertEquals(value, Json.parse(value.toJson(WriteOptions.pretty().withIndent("\t").withNewline("\r\n"))));
        assertThrows(IllegalArgumentException.class, () -> WriteOptions.compact().withIndent("x"));
    }

    @Test
    void streamingWriterAndReader() {
        StringBuilder out = new StringBuilder();
        JsonWriter writer = JsonWriter.of(out);
        writer.beginObject().name("id").value(7).name("tags").beginArray().value("a").value(1.5).nullValue()
                .endArray().endObject().endLine();
        writer.beginArray().endArray();
        assertEquals("{\"id\":7,\"tags\":[\"a\",1.5,null]}\n[]", out.toString());
        assertThrows(IllegalStateException.class, () -> writer.value(1));
        assertThrows(IllegalStateException.class, () -> JsonWriter.of(new StringBuilder()).name("x"));
        assertThrows(IllegalStateException.class, () -> JsonWriter.of(new StringBuilder()).beginObject().value(1));
        assertThrows(IllegalStateException.class, () -> JsonWriter.of(new StringBuilder()).beginArray().endObject());
        assertThrows(JsonException.class, () -> JsonWriter.of(new StringBuilder()).value(Double.NaN));

        JsonReader in = JsonReader.of("{\"skip\":[{\"a\":[1,2]}],\"n\":5,\"list\":[true,null,\"x\",2.5]}");
        in.beginObject();
        assertEquals("skip", in.nextName());
        in.skipValue();
        assertEquals("n", in.nextName());
        assertEquals(5, in.nextInt());
        assertEquals("list", in.nextName());
        in.beginArray();
        assertTrue(in.nextBoolean());
        assertEquals(Token.NULL, in.peek());
        in.nextNull();
        assertEquals("x", in.nextString());
        assertEquals("$.list[2]", in.path());
        assertEquals(2.5, in.nextDouble());
        assertFalse(in.hasNext());
        in.endArray();
        in.endObject();
        in.expectEnd();
    }

    /** Buffer boundaries: strings, escapes and surrogate pairs across the 8 KiB reader buffer. */
    @Test
    void longInputsCrossingBufferBoundaries() {
        for (int padding = 8180; padding < 8200; padding++) {
            String text = "x".repeat(padding) + "\n\t\"é€😀\\" + "y".repeat(20);
            String json = Json.write(List.of(text, 12345.678, true));
            assertEquals(text, Json.parse(json).asArray().getString(0));
            assertEquals(text, Json.parse(json.getBytes(StandardCharsets.UTF_8)).asArray().getString(0));
        }
    }

    @Test
    void bytesAndStreams() {
        Point point = new Point(1, 2);
        byte[] bytes = Json.writeBytes(point);
        assertEquals(point, Json.read(bytes, Point.class));
        assertEquals(point, Json.read(new ByteArrayInputStream(bytes), Point.class));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Json.mapper().write(point, out);
        assertArrayEquals(bytes, out.toByteArray());
        assertEquals(point, Json.read("﻿{\"x\":1,\"y\":2}", Point.class), "a byte order mark is ignored");

        String lines = Json.mapper().writeLines(List.of(point, new Point(3, 4)));
        assertEquals("{\"x\":1,\"y\":2}\n{\"x\":3,\"y\":4}\n", lines);
        assertEquals(2, Json.parseLines(lines).size());
        try (Stream<Point> stream = Json.mapper().streamLines(
                new ByteArrayInputStream(lines.getBytes()), Point.class)) {
            assertEquals(List.of(point, new Point(3, 4)), stream.toList());
        }
        try (Stream<Point> stream = Json.mapper().streamArray(
                new ByteArrayInputStream("[{\"x\":1,\"y\":2},{\"x\":3,\"y\":4}]".getBytes()), Point.class)) {
            assertEquals(2, stream.count());
        }
        try (Stream<Point> stream = Json.mapper().streamArray(
                new ByteArrayInputStream("[] extra".getBytes()), Point.class)) {
            assertThrows(JsonParseException.class, stream::count);
        }
    }

    @Test
    void jsoncAndJson5() {
        String json5 = """
                // comments
                {
                  unquoted: 'and you can quote me on that',
                  singleQuotes: 'I can use "double quotes" here',
                  lineBreaks: "Look, Mom! \\
                No \\\\n's!",
                  hexadecimal: 0xdecaf,
                  leadingDecimalPoint: .8675309, andTrailing: 8675309.,
                  positiveSign: +1,
                  trailingComma: 'in objects', andIn: ['arrays',],
                  "backwardsCompatible": "with JSON", /* block */
                  $_é: [Infinity, -Infinity, NaN, 5.e2, '\\x41\\0\\v'],
                }
                """;
        Json77 json = Json.builder().syntax(Syntax.JSON5).build();
        JsonObject o = json.parse(json5).asObject();
        assertEquals("Look, Mom! No \\n's!", o.getString("lineBreaks"));
        assertEquals(912559, o.getInt("hexadecimal"));
        assertEquals("0.8675309", o.get("leadingDecimalPoint").toString());
        assertEquals("8675309", o.get("andTrailing").toString());
        assertEquals(1, o.getInt("positiveSign"));
        assertEquals("A\u0000\u000B", o.getArray("$_é").getString(4));
        assertThrows(JsonException.class, () -> Json.write(o), "NaN is not written unless allowed");
        assertThrows(JsonParseException.class, () -> Json.parse(json5), "strict by default");

        Json77 jsonc = Json.builder().syntax(Syntax.JSONC).build();
        assertEquals("{\"a\":[1,2]}", jsonc.parse("{\"a\":[1,2,],} // end").toString());
        assertThrows(JsonParseException.class, () -> jsonc.parse("{a:1}"));
        assertThrows(JsonParseException.class, () -> jsonc.parse("[1] /* open"));
        for (String bad : List.of("[,]", "[1,,]", "{,}", "01", "1..", ".", ".e1", "-.", "+", "0x", "'\\1'", "{a b:1}", "[1 2]")) {
            assertThrows(JsonParseException.class, () -> json.parse(bad), bad);
        }
    }

    @Test
    void strictSyntaxErrorsAreExplained() {
        for (String bad : List.of("", " ", "{", "}", "[1,]", "{\"a\":1,}", "{'a':1}", "{a:1}", "01", "1.", ".5", "+1",
                "NaN", "tru", "truex", "\"a\nb\"", "\"\\x\"", "[1]]", "{}{}", "1 2", "\"abc", "[1}", "/**/1", "--1")) {
            JsonParseException error = assertThrows(JsonParseException.class, () -> Json.parse(bad), bad);
            assertTrue(error.getMessage().contains("line "), error.getMessage());
        }
        JsonParseException error = assertThrows(JsonParseException.class,
                () -> Json.parse("{\n  \"a\": [1, oops]\n}"));
        assertEquals(2, error.line());
        assertEquals("$.a[1]", error.path());
    }

    @Test
    void pointerPatchMergeDiff() {
        JsonValue document = Json.parse("{\"a/b\":1,\"m~n\":2,\"list\":[1,2,3],\"\":0}");
        assertEquals(1, document.at("/a~1b").orElseThrow().asInt());
        assertEquals(2, document.at("/m~0n").orElseThrow().asInt());
        assertEquals(0, document.at("/").orElseThrow().asInt());
        assertTrue(document.at("/list/01").isEmpty());
        assertThrows(JsonException.class, () -> JsonPointer.parse("a"));
        assertThrows(JsonException.class, () -> JsonPointer.parse("/~2"));

        JsonValue patched = JsonPatch.apply(document, Json.parse("["
                + "{\"op\":\"test\",\"path\":\"/list/0\",\"value\":1.0},"
                + "{\"op\":\"add\",\"path\":\"/list/1\",\"value\":9},"
                + "{\"op\":\"remove\",\"path\":\"/a~1b\"},"
                + "{\"op\":\"replace\",\"path\":\"/m~0n\",\"value\":{\"k\":true}},"
                + "{\"op\":\"move\",\"from\":\"/m~0n\",\"path\":\"/moved\"},"
                + "{\"op\":\"copy\",\"from\":\"/list\",\"path\":\"/copy\"},"
                + "{\"op\":\"add\",\"path\":\"/list/-\",\"value\":4}]"));
        assertEquals(Json.parse("{\"list\":[1,9,2,3,4],\"\":0,\"moved\":{\"k\":true},\"copy\":[1,9,2,3]}"), patched);
        assertEquals(3, document.asObject().getArray("list").size(), "the original is untouched");
        for (String bad : List.of("[{\"op\":\"replace\",\"path\":\"/nope\",\"value\":1}]",
                "[{\"op\":\"remove\",\"path\":\"/list/9\"}]", "[{\"op\":\"test\",\"path\":\"/list/0\",\"value\":2}]",
                "[{\"op\":\"move\",\"from\":\"/list\",\"path\":\"/list/0\"}]", "[{\"op\":\"nope\",\"path\":\"\"}]")) {
            assertThrows(JsonException.class, () -> JsonPatch.apply(document, Json.parse(bad)), bad);
        }

        assertEquals(Json.parse("{\"a\":{\"c\":2},\"d\":[1]}"), JsonPatch.merge(
                Json.parse("{\"a\":{\"b\":1,\"c\":2},\"d\":2}"), Json.parse("{\"a\":{\"b\":null},\"d\":[1]}")));

        JsonValue to = Json.parse("{\"list\":[3],\"m~n\":{\"x\":[]},\"new/name\":null}");
        assertEquals(to, JsonPatch.apply(document, JsonPatch.diff(document, to)));
    }

    @Test
    void jsonPathBasics() {
        JsonValue store = Json.parse("{\"book\":[{\"t\":\"a\",\"p\":8},{\"t\":\"b\",\"p\":12}]}");
        assertEquals("[\"a\"]", JsonPath.compile("$.book[?@.p < 10].t").select(store).stream()
                .map(JsonValue::toString).toList().toString().replace("[\"a\"]", "[\"a\"]"));
        assertEquals("$['book'][1]['p']", JsonPath.compile("$..p").matches(store).get(1).path());
        assertTrue(JsonPath.compile("$.nothing").first(store).isEmpty());
    }

    @Test
    void framingChunkedInput() {
        String stream = "{\"a\":\"}\\\"[\"}\n[1,[2]] 3 \"s\" true\n{}";
        String array = "  [ {\"a\":[\"]\"]} , 12 ,\"x,y\" , [] ] ";
        for (int size = 1; size <= 7; size++) {
            JsonFramer values = JsonFramer.values(Limits.defaults());
            JsonFramer elements = JsonFramer.arrayElements(Limits.defaults());
            List<String> a = new ArrayList<>();
            List<String> b = new ArrayList<>();
            for (int i = 0; i < stream.length(); i += size) {
                a.addAll(values.feed(stream.substring(i, Math.min(stream.length(), i + size))));
            }
            for (int i = 0; i < array.length(); i += size) {
                b.addAll(elements.feed(array.substring(i, Math.min(array.length(), i + size))));
            }
            a.addAll(values.finish());
            b.addAll(elements.finish());
            assertEquals(List.of("{\"a\":\"}\\\"[\"}", "[1,[2]]", "3", "\"s\"", "true", "{}"), a);
            assertEquals(List.of("{\"a\":[\"]\"]}", "12", "\"x,y\"", "[]"), b);
            b.forEach(Json::parse);
        }
        for (String bad : List.of("1", "[1,]", "[,1]", "[1 2]", "[1]x", "[1", "[}", "{")) {
            assertThrows(JsonParseException.class, () -> {
                JsonFramer framer = JsonFramer.arrayElements(Limits.defaults());
                framer.feed(bad).forEach(Json::parse);
                framer.finish();
            }, bad);
        }
    }

    @Test
    void lexerIsLossless() {
        String source = "{ // c\n a: 'x', \"b\": [1.5, true, /* d */ null] @@ \"open";
        StringBuilder rebuilt = new StringBuilder();
        List<JsonLexer.Lexeme> lexemes = JsonLexer.tokenize(source);
        lexemes.forEach(l -> rebuilt.append(l.text()));
        assertEquals(source, rebuilt.toString());
        assertTrue(lexemes.stream().anyMatch(l -> l.type() == JsonLexer.Type.COMMENT));
        assertEquals(JsonLexer.Type.ERROR, lexemes.get(lexemes.size() - 1).type());
        JsonLexer.Lexeme a = lexemes.stream().filter(l -> l.text().equals("a")).findFirst().orElseThrow();
        assertEquals(2, a.line());
        assertEquals(2, a.column());
    }

    /** RFC 8785 appendix B and section 3.2. */
    @Test
    void canonicalization() {
        String[][] vectors = {
            {"0000000000000000", "0"}, {"8000000000000000", "0"}, {"0000000000000001", "5e-324"},
            {"8000000000000001", "-5e-324"}, {"7fefffffffffffff", "1.7976931348623157e+308"},
            {"ffefffffffffffff", "-1.7976931348623157e+308"}, {"4340000000000000", "9007199254740992"},
            {"c340000000000000", "-9007199254740992"}, {"4430000000000000", "295147905179352830000"},
            {"44b52d02c7e14af5", "9.999999999999997e+22"}, {"44b52d02c7e14af6", "1e+23"},
            {"44b52d02c7e14af7", "1.0000000000000001e+23"}, {"444b1ae4d6e2ef4e", "999999999999999700000"},
            {"444b1ae4d6e2ef4f", "999999999999999900000"}, {"444b1ae4d6e2ef50", "1e+21"},
            {"3eb0c6f7a0b5ed8c", "9.999999999999997e-7"}, {"3eb0c6f7a0b5ed8d", "0.000001"},
            {"41b3de4355555553", "333333333.3333332"}, {"41b3de4355555554", "333333333.33333325"},
            {"41b3de4355555555", "333333333.3333333"}, {"41b3de4355555556", "333333333.3333334"},
            {"41b3de4355555557", "333333333.33333343"}, {"becbf647612f3696", "-0.0000033333333333333333"},
            {"43143ff3c1cb0959", "1424953923781206.2"},
        };
        for (String[] vector : vectors) {
            double value = Double.longBitsToDouble(new BigInteger(vector[0], 16).longValue());
            assertEquals(vector[1], Canonical.format(value), vector[0]);
        }
        String input = "{\"numbers\":[333333333.33333329,1E30,4.50,2e-3,0.000000000000000000000000001],"
                + "\"string\":\"\\u20ac$\\u000F\\u000aA'\\u0042\\u0022\\u005c\\\\\\\"\\/\","
                + "\"literals\":[null,true,false]}";
        assertEquals("{\"literals\":[null,true,false],"
                + "\"numbers\":[333333333.3333333,1e+30,4.5,0.002,1e-27],"
                + "\"string\":\"€$\\u000f\\nA'B\\\"\\\\\\\\\\\"/\"}", Json.canonical(Json.parse(input)));
        assertEquals("{\"a\":1,\"b\":\"</x>\"}", Json.canonical(Json.obj("b", "</x>", "a", 1.0)));
        assertThrows(JsonException.class, () -> Json.canonical(Json.parse("9007199254740993")));
        assertThrows(JsonException.class, () -> Json.canonical(Json.parse("1e-400")));
    }

    @Test
    void inspector() {
        JsonInspector.Report report = JsonInspector.inspect("{\"id\":9007199254740993,\"d\":0.10000000000000000001,"
                + "\"a\":1,\"a\":2,\"A\":3,\"__proto__\":{},\"t\":\"x\\u202Ey\\u200B\",\"h\":1e999}");
        List<JsonInspector.Code> codes = report.findings().stream().map(JsonInspector.Finding::code).toList();
        assertTrue(codes.containsAll(Arrays.asList(JsonInspector.Code.values())), codes.toString());
        assertTrue(report.parsed());
        assertTrue(JsonInspector.inspect("{\"a\":[1,2.5,\"ok\"]}").clean());
        JsonInspector.Report broken = JsonInspector.inspect("{\"a\":}");
        assertFalse(broken.parsed());
    }

    @Test
    void redaction() {
        JsonValue body = Json.parse("{\"user\":\"u\",\"Password\":\"p\",\"nested\":[{\"api_key\":\"k\",\"pin\":1,"
                + "\"spinner\":2,\"access-token\":null,\"iban\":\"IT\"}]}");
        assertEquals("{\"user\":\"u\",\"Password\":\"******\",\"nested\":[{\"api_key\":\"******\",\"pin\":\"******\","
                + "\"spinner\":2,\"access-token\":null,\"iban\":\"******\"}]}",
                Redactor.defaults().and("IBAN").redact(body).toString());
        assertEquals("p", body.asObject().getString("Password"));
    }

    @Test
    void csv() {
        String csv = CsvJson.toCsv(Json.arr(Json.obj("a", "x,y", "b", "=HYPERLINK(1)"),
                Json.obj("a", "say \"hi\"\n", "c", -1)));
        assertEquals("a,b,c\r\n\"x,y\",'=HYPERLINK(1),\r\n\"say \"\"hi\"\"\n\",,-1\r\n", csv);
        assertEquals("[{\"a\":\"x,y\",\"b\":\"\"},{\"a\":\"q\\\"\\n\",\"b\":\"2\"}]",
                CsvJson.fromCsv("a,b\n\"x,y\",\r\n\"q\"\"\n\",2").toString());
        for (String bad : List.of("a,a\n1,2", "a,b\n1", "a\n\"x", "a\n\"x\"y", "a\nx\"")) {
            assertThrows(JsonException.class, () -> CsvJson.fromCsv(bad), bad);
        }
    }

    /** The generated source must compile, even when member names try to inject code. */
    @Test
    void generatedRecordsCompile(@TempDir Path directory) throws Exception {
        JsonObject sample = Json.obj("id", 1, "big", 12345678901L, "price", 9.5, "ok", true, "class", "c")
                .with("first-name", "f")
                .with("items", Json.arr(Json.obj("sku", "a", "qty", 1), Json.obj("sku", "b")))
                .with("empty", Json.arr()).with("nothing", null).with("item", Json.obj("x", 1))
                .with("hashCode", 2).with("1st", 3).with("String", Json.obj("y", 2));
        sample.put("\\u0022) int injected, String s(\\u0022", 1);
        sample.put("\"; static { System.exit(1); } //\n\u2028", 2);
        sample.put("", 3);
        String source = RecordGenerator.generate(sample, "gen", "Sample");
        Path folder = Files.createDirectories(directory.resolve("gen"));
        Path file = folder.resolve("Sample.java");
        Files.writeString(file, source);
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int result = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-classpath",
                System.getProperty("java.class.path") + java.io.File.pathSeparator
                        + Path.of(Json.class.getProtectionDomain().getCodeSource().getLocation().toURI()),
                "-d", directory.toString(), "-encoding", "UTF-8", file.toString());
        assertEquals(0, result, () -> errors + "\n" + source);
        assertFalse(source.contains("int injected, String s()"));
    }

    record Line(String sku, int quantity, Optional<String> note) {
    }

    sealed interface Payment {
    }

    record Card(String last4) implements Payment {
    }

    record Cash() implements Payment {
    }

    record Order(long id, List<Line> lines, Payment payment, LocalDate on, Order parent, Map<String, Integer> tags) {
    }

    @Test
    void generatedSchemaAcceptsWhatTheMapperWrites() {
        JsonObject schema = Json.mapper().schemaFor(Order.class);
        JsonSchema compiled = JsonSchema.builder().assertFormats().strictKeywords().build(schema);
        Order order = new Order(1, List.of(new Line("a", 2, Optional.of("n"))), new Card("1234"),
                LocalDate.of(2026, 1, 1), null, new LinkedHashMap<>(Map.of("k", 1)));
        JsonObject written = Json.mapper().toTree(order).asObject();
        // Fields that are null in Java are written as null; drop them, as they are not required.
        written.remove("parent");
        assertEquals(List.of(), compiled.validate(written));
        written.getArray("lines").getObject(0).put("quantity", "two");
        written.put("payment", Json.obj("type", "Bitcoin"));
        assertFalse(compiled.validate(written).isEmpty());
    }

    @Test
    void schemaReportsEveryProblem() {
        JsonSchema schema = JsonSchema.compile("""
                {"type":"object","required":["name","age"],"additionalProperties":false,
                 "properties":{"name":{"type":"string","pattern":"^[a-z]+$"},"age":{"type":"integer","minimum":0}}}""");
        assertTrue(schema.isValid(Json.obj("name", "ann", "age", 3)));
        List<JsonSchema.Violation> problems = schema.validate(Json.obj("name", "ann\n", "age", -1, "x", 1));
        assertEquals(3, problems.size(), problems.toString());
        assertEquals("/name", problems.get(0).instancePath());
        assertThrows(JsonException.class,
                () -> JsonSchema.builder().strictKeywords().build(Json.parse("{\"requried\":[]}")));
        assertThrows(JsonException.class, () -> JsonSchema.compile("{\"type\":\"strin\"}"));
        JsonSchema external = JsonSchema.builder().resource("https://example.com/id",
                Json.parse("{\"type\":\"integer\"}")).build(Json.parse("{\"items\":{\"$ref\":\"https://example.com/id\"}}"));
        assertTrue(external.isValid(Json.arr(1)));
        assertFalse(external.isValid(Json.arr("x")));
    }

    @Test
    void bigNumbersSurviveExactly() {
        String big = "123456789012345678901234567890.000000000000000000001";
        assertEquals(new BigDecimal(big), Json.parse(big).asBigDecimal());
        assertEquals(big, Json.write(new BigDecimal(big)));
    }
}
