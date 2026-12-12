package io.github.b077as.json;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ConcurrentModificationException;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fast paths skip work only when the result is certain to be the same. These tests hold each one
 * to the general rule it stands in for.
 */
class FastPathTest {

    // ------------------------------------------------------------- JsonObject, small and large

    /** Small objects are kept in arrays, larger ones in a map: both must behave as one map would. */
    @Test
    void smallAndLargeObjectsBehaveLikeAnOrderedMap() {
        for (int size = 0; size <= 40; size++) {
            JsonObject object = new JsonObject();
            LinkedHashMap<String, JsonValue> expected = new LinkedHashMap<>();
            for (int i = 0; i < size; i++) {
                object.put("k" + i, i);
                expected.put("k" + i, JsonNumber.of(i));
            }
            assertEquals(expected.keySet().stream().toList(), List.copyOf(object.names()));
            assertEquals(expected, object.asMap());
            assertEquals(object.asMap(), expected);
            assertEquals(expected.hashCode(), object.hashCode());
            assertEquals(size, object.size());
            if (size > 2) {
                // Replacing keeps the position; removing and adding again moves to the end.
                object.put("k1", "replaced");
                expected.put("k1", new JsonString("replaced"));
                assertEquals(expected.keySet().stream().toList(), List.copyOf(object.names()));
                assertEquals(JsonNumber.of(2), object.remove("k2"));
                expected.remove("k2");
                assertNull(object.remove("k2"));
                assertFalse(object.has("k2"));
                object.put("k2", true);
                expected.put("k2", JsonBool.TRUE);
                assertEquals(expected.keySet().stream().toList(), List.copyOf(object.names()));
                assertEquals(expected, object.asMap());
                assertEquals(expected.hashCode(), object.hashCode());
            }
        }
    }

    @Test
    void equalObjectsAreEqualWhateverTheirFormAndOrder() {
        JsonObject small = new JsonObject();
        JsonObject large = new JsonObject();
        for (int i = 0; i < 30; i++) {
            large.put("k" + i, i);
        }
        for (int i = 29; i >= 0; i--) {
            small.put("k" + i, i);
        }
        assertEquals(large, small);
        assertEquals(large.hashCode(), small.hashCode());
        // Take the large one down to a size the small form could hold: it stays equal.
        for (int i = 5; i < 30; i++) {
            large.remove("k" + i);
            small.remove("k" + i);
        }
        assertEquals(large, small);
        assertEquals(small, Json.parse("{\"k4\":4,\"k3\":3,\"k2\":2,\"k1\":1,\"k0\":0}"));
        small.put("k0", 1);
        assertNotEquals(large, small);
    }

    @Test
    void viewsFollowChangesAcrossBothForms() {
        JsonObject object = new JsonObject().with("a", 1);
        Set<String> names = object.names();
        Map<String, JsonValue> map = object.asMap();
        for (int i = 0; i < 20; i++) {
            object.put("n" + i, i);
        }
        assertEquals(21, names.size());
        assertTrue(names.contains("n19"));
        assertEquals("a", names.iterator().next());
        assertEquals(JsonNumber.of(19), map.get("n19"));
        assertThrows(UnsupportedOperationException.class, () -> names.remove("a"));
        assertThrows(UnsupportedOperationException.class, () -> map.put("x", JsonNull.INSTANCE));
    }

    @Test
    void iteratorsRemoveAndFailFastInBothForms() {
        for (int size : new int[] {5, 30}) {
            JsonObject object = new JsonObject();
            for (int i = 0; i < size; i++) {
                object.put("k" + i, i);
            }
            Iterator<Map.Entry<String, JsonValue>> iterator = object.iterator();
            assertThrows(IllegalStateException.class, iterator::remove);
            iterator.next();
            iterator.remove();
            Map.Entry<String, JsonValue> second = iterator.next();
            assertEquals("k1", second.getKey());
            second.setValue(new JsonString("set"));
            assertEquals("set", object.getString("k1"));
            assertEquals(size - 1, object.size());
            assertFalse(object.has("k0"));

            Iterator<Map.Entry<String, JsonValue>> concurrent = object.iterator();
            concurrent.next();
            object.put("added", 1);
            assertThrows(ConcurrentModificationException.class, concurrent::next);
        }
        // Growing past the small form while iterating is also a concurrent change.
        JsonObject growing = new JsonObject().with("a", 1).with("b", 2);
        Iterator<Map.Entry<String, JsonValue>> iterator = growing.iterator();
        iterator.next();
        for (int i = 0; i < 20; i++) {
            growing.put("g" + i, i);
        }
        assertTrue(iterator.hasNext());
        assertThrows(ConcurrentModificationException.class, iterator::next);
    }

    @Test
    void deepCopiesAreIndependentInBothForms() {
        for (int size : new int[] {3, 30}) {
            JsonObject object = new JsonObject();
            for (int i = 0; i < size; i++) {
                object.put("k" + i, Json.arr(i));
            }
            JsonObject copy = object.deepCopy();
            assertEquals(object, copy);
            copy.getArray("k0").add(99);
            copy.put("extra", 1);
            assertEquals(1, object.getArray("k0").size());
            assertFalse(object.has("extra"));
        }
    }

    @Test
    void duplicatesAreFoundInSmallAndLargeObjects() {
        for (int size : new int[] {1, 15, 16, 17, 40}) {
            StringBuilder json = new StringBuilder("{");
            for (int i = 0; i < size; i++) {
                json.append("\"k").append(i).append("\":").append(i).append(',');
            }
            String text = json.append("\"k0\":\"again\"}").toString();
            assertThrows(JsonParseException.class, () -> Json.parse(text));
            JsonObject first = Json.builder().duplicateKeys(DuplicateKeys.FIRST_WINS).build().parse(text).asObject();
            assertEquals(0, first.getInt("k0"));
            assertEquals(size, first.size());
            JsonObject last = Json.builder().duplicateKeys(DuplicateKeys.LAST_WINS).build().parse(text).asObject();
            assertEquals("again", last.getString("k0"));
            assertEquals("k0", last.names().iterator().next());
            assertEquals(size, last.size());
        }
    }

    // ------------------------------------------------------------- writer

    /** The escape table only lets plain characters skip the rules; the output must not change. */
    @Test
    void escapingFollowsTheRulesForEveryOptionCombination() {
        String[] pieces = {"a", "Z", "0", " ", "\"", "\\", "/", "<", "</", "<!", ">", "&", "'", "\u007f", "\u0000",
            "\u001f", "\b", "\f", "\n", "\r", "\t", "é", " ", " ", "😀", "\ud800", "\udc00",
            "�", "中", "\u0080", "ÿ"};
        Random random = new Random(77);
        for (int round = 0; round < 3000; round++) {
            StringBuilder text = new StringBuilder();
            for (int i = random.nextInt(12); i >= 0; i--) {
                text.append(pieces[random.nextInt(pieces.length)]);
            }
            for (int flags = 0; flags < 8; flags++) {
                boolean html = (flags & 1) != 0;
                boolean script = (flags & 2) != 0;
                boolean ascii = (flags & 4) != 0;
                WriteOptions options = WriteOptions.compact().withHtmlSafe(html).withScriptSafe(script)
                        .withAsciiOnly(ascii);
                assertEquals(reference(text.toString(), html, script, ascii),
                        new JsonString(text.toString()).toJson(options), "flags " + flags);
            }
        }
    }

    /** How strings were escaped before the fast path existed, kept here as the specification. */
    private static String reference(String s, boolean htmlSafe, boolean scriptSafe, boolean asciiOnly) {
        StringBuilder out = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                String replacement = switch (c) {
                    case '"' -> "\\\"";
                    case '\\' -> "\\\\";
                    case '\b' -> "\\b";
                    case '\f' -> "\\f";
                    case '\n' -> "\\n";
                    case '\r' -> "\\r";
                    case '\t' -> "\\t";
                    default -> null;
                };
                boolean hex = switch (c) {
                    case '<' -> htmlSafe || scriptSafe && i + 1 < s.length()
                            && (s.charAt(i + 1) == '/' || s.charAt(i + 1) == '!');
                    case '>', '&', '\'' -> htmlSafe;
                    case 0x7F -> asciiOnly;
                    default -> replacement == null && c < 0x20;
                };
                out.append(replacement != null ? replacement : hex ? String.format("\\u%04x", (int) c) : c);
            } else if (Character.isHighSurrogate(c) && i + 1 < s.length()
                    && Character.isLowSurrogate(s.charAt(i + 1))) {
                if (asciiOnly) {
                    out.append(String.format("\\u%04x\\u%04x", (int) c, (int) s.charAt(i + 1)));
                } else {
                    out.append(c).append(s.charAt(i + 1));
                }
                i++;
            } else if (Character.isSurrogate(c)) {
                out.append(asciiOnly ? "\\ufffd" : "�");
            } else if (asciiOnly || c == 0x2028 || c == 0x2029) {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }

    @Test
    void mapKeysThatWriteTheSameNameAreStillRefused() {
        Map<String, Integer> identity = new IdentityHashMap<>();
        identity.put("a", 1);
        identity.put(new String("a".toCharArray()), 2);
        assertThrows(JsonBindException.class, () -> Json.write(identity));
        Map<Object, Integer> mixed = new LinkedHashMap<>();
        mixed.put("1", 1);
        mixed.put(1, 2);
        assertThrows(JsonBindException.class, () -> Json.write(mixed));
        // Plain string-keyed maps skip that check: their keys are distinct already.
        assertEquals(Map.of("a", 1, "b", 2), Json.read(Json.write(Map.of("a", 1, "b", 2)), Map.class));
        assertEquals("{\"a\":1}", Json.write(new java.util.TreeMap<>(Map.of("a", 1))));
    }

    @Test
    void cyclesAreFoundAtAnyDepth() {
        for (int depth : new int[] {1, 15, 16, 17, 40}) {
            List<Object> root = new ArrayList<>();
            List<Object> current = root;
            for (int i = 0; i < depth; i++) {
                List<Object> next = new ArrayList<>();
                current.add(next);
                current = next;
            }
            current.add(root);
            JsonBindException e = assertThrows(JsonBindException.class, () -> Json.write(root));
            assertTrue(e.getMessage().startsWith("cycle detected"), e.getMessage());
        }
        // The same list twice side by side is not a cycle.
        List<Integer> shared = List.of(1);
        List<Object> twice = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            twice.add(List.of(List.of(shared, shared)));
        }
        assertEquals(40, Json.parse(Json.write(twice)).asArray().size());

        List<Object> deep = new ArrayList<>();
        List<Object> current = deep;
        for (int i = 0; i < 2500; i++) {
            List<Object> next = new ArrayList<>();
            current.add(next);
            current = next;
        }
        assertThrows(JsonBindException.class, () -> Json.write(deep));
    }

    enum Planet {
        EARTH {
            @Override
            int moons() {
                return 1;
            }
        },
        MARS;

        int moons() {
            return 2;
        }
    }

    static final class Flag extends AtomicBoolean {
        Flag(boolean value) {
            super(value);
        }
    }

    @Test
    void valuesAreWrittenByTheirKindAsBefore() {
        assertEquals("[\"EARTH\",\"MARS\"]", Json.write(List.of(Planet.EARTH, Planet.MARS)));
        assertEquals("true", Json.write(new Flag(true)));
        assertEquals("\"dir/file\"", Json.write(Path.of("dir", "file")).replace("\\\\", "/"));
        assertThrows(JsonBindException.class, () -> Json.write(new IllegalStateException("secret")));
        assertThrows(JsonBindException.class, () -> Json.write((Runnable) () -> { }));
    }

    // ------------------------------------------------------------- reader

    /** Numbers and literals that straddle the end of the read buffer take the general path. */
    @Test
    void wordsAcrossTheBufferEdgeReadTheSame() {
        String words = "123.5e3,true,false,null,-0,7";
        for (int padding = 8150; padding <= 8200; padding++) {
            String json = "[" + " ".repeat(padding) + words + "]";
            JsonArray expected = Json.arr(JsonNumber.parse("123.5e3"), true, false, null, JsonNumber.parse("-0"), 7);
            assertEquals(expected, Json.parse(json));
            assertEquals(expected, Json.parse(new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8))));
            assertEquals("123.5e3", Json.parse(json).asArray().get(0).asNumber().text());
        }
    }

    @Test
    void numberLengthLimitIsExactOnEveryPath() {
        Json77 json = Json.builder().limits(Limits.defaults().withMaxNumberLength(20)).build();
        String twenty = "1".repeat(20);
        String longer = "1".repeat(21);
        for (int padding : new int[] {0, 8180, 8185, 8191}) {
            String pad = " ".repeat(padding);
            assertEquals(new BigInteger(twenty), json.parse("[" + pad + twenty + "]").asArray().get(0).asBigInteger());
            assertThrows(JsonLimitException.class, () -> json.parse("[" + pad + longer + "]"));
            assertThrows(JsonLimitException.class, () -> json.parse(new ByteArrayInputStream(
                    ("[" + pad + longer + "]").getBytes(StandardCharsets.UTF_8))));
        }
        assertEquals(new BigInteger(twenty), json.parse(twenty).asBigInteger());
        assertThrows(JsonLimitException.class, () -> json.parse(longer));
    }

    @Test
    void shortInputsAndEmptyInputs() {
        assertEquals(JsonNumber.of(1), Json.parse("1"));
        assertEquals(JsonNumber.of(1), Json.parse(new byte[] {'1'}));
        assertThrows(JsonParseException.class, () -> Json.parse(""));
        assertThrows(JsonParseException.class, () -> Json.parse(new byte[0]));
        assertEquals(new JsonString("😀"), Json.parse("\"😀\"".getBytes(StandardCharsets.UTF_8)));
        assertThrows(JsonParseException.class, () -> Json.parse("tru"));
        assertThrows(JsonParseException.class, () -> Json.parse("truex"));
        assertThrows(JsonParseException.class, () -> Json.parse("[nul]"));
    }

    @Test
    void plainNumbersGetTheSmallestFittingType() {
        Map<String, Class<?>> expected = new LinkedHashMap<>();
        expected.put("0", Integer.class);
        expected.put("-0", Integer.class);
        expected.put("2147483647", Integer.class);
        expected.put("-2147483648", Integer.class);
        expected.put("2147483648", Long.class);
        expected.put("-2147483649", Long.class);
        expected.put("999999999999999999", Long.class);
        expected.put("9223372036854775807", Long.class);
        expected.put("-9223372036854775808", Long.class);
        expected.put("9223372036854775808", BigInteger.class);
        expected.put("1.5", Double.class);
        expected.forEach((text, type) -> {
            Object value = Json.read(text, Object.class);
            assertEquals(type, value.getClass(), text);
            assertEquals(0, new java.math.BigDecimal(text).compareTo(new java.math.BigDecimal(value.toString())), text);
        });
    }
}
