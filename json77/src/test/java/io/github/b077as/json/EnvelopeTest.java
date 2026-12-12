package io.github.b077as.json;

import io.github.b077as.json.annotation.JsonDiscriminator;
import io.github.b077as.json.annotation.JsonStrict;
import io.github.b077as.json.annotation.JsonTypeName;
import io.github.b077as.json.bind.NamingStrategy;
import io.github.b077as.json.schema.JsonSchema;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {"type": ..., "payload": ...} messages, and the small tree conveniences. */
class EnvelopeTest {

    @JsonDiscriminator(content = "payload", names = NamingStrategy.SCREAMING_SNAKE_CASE)
    sealed interface Inbound {
    }

    record ChannelMessageEdit(UUID messageId, String content) implements Inbound {
    }

    record Ping() implements Inbound {
    }

    @JsonTypeName("E2EE_KEY")
    record KeyExchange(String key) implements Inbound {
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    static final class ChannelJoin implements Inbound {
        private String channel;
    }

    @JsonStrict
    record Strict(int n) implements Inbound {
    }

    private static String handle(Inbound message) {
        if (message instanceof ChannelMessageEdit edit) {
            return "edit " + edit.content();
        }
        return message.getClass().getSimpleName();
    }

    @Test
    void readsAndWritesEnvelopes() {
        UUID id = UUID.randomUUID();
        String wire = "{\"type\":\"CHANNEL_MESSAGE_EDIT\",\"payload\":{\"messageId\":\"" + id
                + "\",\"content\":\"hi\"}}";
        Inbound read = Json.read(wire, Inbound.class);
        assertEquals("edit hi", handle(read));
        assertEquals(wire, Json.write(read));
        // Reading the subtype itself takes the envelope or the bare payload.
        assertEquals(read, Json.read(wire, ChannelMessageEdit.class));
        assertEquals("hi", Json.read("{\"content\":\"hi\"}", ChannelMessageEdit.class).content());

        for (String empty : List.of("{\"type\":\"PING\"}", "{\"type\":\"PING\",\"payload\":null}",
                "{\"type\":\"PING\",\"payload\":{}}")) {
            assertInstanceOf(Ping.class, Json.read(empty, Inbound.class));
        }
        assertEquals("{\"type\":\"PING\",\"payload\":{}}", Json.write(new Ping()));
        assertEquals(new KeyExchange("k"), Json.read("{\"type\":\"E2EE_KEY\",\"payload\":{\"key\":\"k\"}}",
                Inbound.class));
        assertEquals("general", ((ChannelJoin) Json.read(
                "{\"type\":\"CHANNEL_JOIN\",\"payload\":{\"channel\":\"general\"}}", Inbound.class)).getChannel());
        List<Inbound> many = Json.read(Json.write(List.of(new Ping(), new ChannelJoin("a"))),
                new TypeRef<List<Inbound>>() {
                });
        assertEquals(2, many.size());
    }

    @Test
    void badEnvelopesAreRejected() {
        for (String bad : List.of("{}", "{\"type\":\"NOPE\",\"payload\":{}}", "{\"type\":5}",
                "{\"payload\":{}}", "{\"type\":\"java.lang.Runtime\",\"payload\":{}}",
                "{\"type\":\"CHANNEL_JOIN\",\"payload\":[1]}", "{\"type\":\"CHANNEL_JOIN\",\"payload\":\"x\"}",
                "{\"type\":\"STRICT\",\"payload\":{\"n\":1,\"extra\":2}}")) {
            assertThrows(JsonBindException.class, () -> Json.read(bad, Inbound.class), bad);
        }
        assertThrows(JsonBindException.class, () -> Json.builder().failOnUnknown().build()
                .read("{\"type\":\"PING\",\"extra\":1}", Inbound.class));
        JsonBindException error = assertThrows(JsonBindException.class, () -> Json.read(
                "{\"type\":\"CHANNEL_MESSAGE_EDIT\",\"payload\":{\"messageId\":\"x\"}}", Inbound.class));
        assertEquals("$.payload.messageId", error.path());
    }

    @Test
    void schemaDescribesTheEnvelope() {
        JsonSchema schema = JsonSchema.compile(Json.mapper().schemaFor(Inbound.class));
        assertTrue(schema.isValid(Json.parse("{\"type\":\"CHANNEL_JOIN\",\"payload\":{\"channel\":\"a\"}}")));
        assertTrue(schema.isValid(Json.parse("{\"type\":\"PING\"}")));
        assertFalse(schema.isValid(Json.parse("{\"type\":\"NOPE\"}")));
    }

    record Point(int x, int y) {
    }

    @Test
    void treeConveniences() {
        JsonObject o = Json.parse("{\"s\":\"text\",\"n\":5,\"ns\":\"7\",\"d\":1.5,\"b\":\"TRUE\",\"o\":{\"x\":1,"
                + "\"y\":2},\"a\":[1],\"z\":null,\"huge\":\"1e999999999\"}").asObject();
        assertEquals("text", o.optString("s"));
        assertEquals("5", o.optString("n"));
        assertEquals("{\"x\":1,\"y\":2}", o.optString("o"));
        assertEquals("", o.optString("missing"));
        assertEquals("d", o.optString("z", "d"));
        assertEquals(5, o.optInt("n", -1));
        assertEquals(7, o.optInt("ns", -1));
        assertEquals(-1, o.optInt("d", -1));
        assertEquals(-1, o.optInt("s", -1));
        assertEquals(-1, o.optLong("huge", -1));
        assertEquals(1.5, o.optDouble("d", 0));
        assertTrue(o.optBoolean("b", false));
        assertFalse(o.optBoolean("n", false));
        assertEquals(0, o.optObject("missing").size());
        assertEquals(1, o.optArray("a").size());
        assertEquals("none", o.optObject("missing").optObject("deeper").optString("name", "none"));
        assertFalse(o.has("missing"), "reading never adds members");

        Point point = o.get("o").as(Point.class);
        assertEquals(new Point(1, 2), point);
        assertEquals(List.of(1), o.get("a").as(new TypeRef<List<Integer>>() {
        }));
    }

    @Test
    void closingTagEscapingCanBeTurnedOff() {
        JsonValue value = JsonValue.of("</b><!x>");
        assertEquals("\"\\u003c/b>\\u003c!x>\"", value.toJson(WriteOptions.compact()));
        assertEquals("\"</b><!x>\"", value.toJson(WriteOptions.compact().withScriptSafe(false)));
    }
}
