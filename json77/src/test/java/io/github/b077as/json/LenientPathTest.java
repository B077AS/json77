package io.github.b077as.json;

import io.github.b077as.json.query.JsonPath;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The expectations of endpoint-studio's JsonPathTest, run against {@link JsonPath#compileLenient}. */
class LenientPathTest {

    private static final JsonValue STORE = Json.parse("""
            { "store": {
                "book": [
                  { "category": "reference", "author": "Nigel Rees", "title": "Sayings of the Century", "price": 8.95 },
                  { "category": "fiction", "author": "Evelyn Waugh", "title": "Sword of Honour", "price": 12.99 },
                  { "category": "fiction", "author": "Herman Melville", "title": "Moby Dick", "isbn": "0-553-21311-3", "price": 8.99 },
                  { "category": "fiction", "author": "J. R. R. Tolkien", "title": "The Lord of the Rings", "isbn": "0-395-19395-8", "price": 22.99 }
                ],
                "bicycle": { "color": "red", "price": 399 }
              },
              "odd key": { "with.dot": 1 },
              "nil": null
            }""");

    private static List<String> eval(String path) {
        return JsonPath.compileLenient(path).select(STORE).stream()
                .map(v -> v.kind() == JsonValue.Kind.STRING ? v.asString() : v.toString()).toList();
    }

    @Test
    void basics() {
        assertEquals(List.of("Nigel Rees"), eval("$.store.book[0].author"));
        assertEquals(List.of("Nigel Rees"), eval("store.book[0].author"), "the leading $ is optional");
        assertEquals(List.of("J. R. R. Tolkien"), eval("$.store.book[-1].author"));
        assertEquals(List.of("1"), eval("$['odd key']['with.dot']"));
        assertEquals(List.of("1"), eval("$[\"odd key\"][\"with.dot\"]"));
        assertEquals(List.of("null"), eval("$.nil"));
        assertEquals(List.of(), eval("$.missing.deeper"));
        assertEquals(List.of("4"), eval("$.store.book.length"));
        assertEquals("[5]", JsonPath.compileLenient("content-type.length()")
                .select(Json.obj("content-type", "a/b+c")).toString());
    }

    @Test
    void wildcardsDescentUnionsAndSlices() {
        assertEquals(List.of("Nigel Rees", "Evelyn Waugh", "Herman Melville", "J. R. R. Tolkien"),
                eval("$.store.book[*].author"));
        assertEquals(List.of("Nigel Rees", "Evelyn Waugh", "Herman Melville", "J. R. R. Tolkien"), eval("$..author"));
        assertEquals(5, eval("$.store..price").size());
        assertEquals(List.of("Sayings of the Century", "Moby Dick"), eval("$.store.book[0,2].title"));
        assertEquals(List.of("Sword of Honour", "Moby Dick"), eval("$.store.book[1:3].title"));
        assertEquals(List.of("Sayings of the Century", "Moby Dick"), eval("$.store.book[::2].title"));
        assertEquals(List.of("The Lord of the Rings", "Moby Dick"), eval("$.store.book[-1:-3:-1].title"));
        assertEquals(List.of("The Lord of the Rings"), eval("$.store.book[-1:].title"));
        assertEquals(2, eval("$.store.*").size());
    }

    @Test
    void filters() {
        assertEquals(List.of("Sayings of the Century", "Moby Dick"), eval("$.store.book[?(@.price < 10)].title"));
        assertEquals(List.of("Moby Dick", "The Lord of the Rings"), eval("$..book[?(@.isbn)].title"));
        assertEquals(List.of("Sayings of the Century", "Sword of Honour"), eval("$..book[?(!@.isbn)].title"));
        assertEquals(List.of("Moby Dick"), eval("$..book[?(@.category == 'fiction' && @.price < 10)].title"));
        assertEquals(List.of("Sayings of the Century", "The Lord of the Rings"),
                eval("$..book[?(@.price > 20 || @.category == \"reference\")].title"));
        assertEquals(List.of("Herman Melville"), eval("$..book[?(@.author =~ 'Mel.*')].author"));
        assertEquals(List.of("Herman Melville"), eval("$..book[?(@.author =~ /melville/i)].author"));
        assertEquals(List.of("Sword of Honour"), eval("$..book[?@.price == 12.99].title"));
        assertEquals(List.of("Sayings of the Century"), eval("$..book[?(@.title.length() > 21)].title"));
        assertEquals(List.of("Sword of Honour"), eval("$..book[?(@.price == $.store.book[1].price)].title"));
        assertEquals(4, eval("$..book[?(@.price >= 8.95)]").size());
        assertEquals(List.of(), eval("$..book[?(@.price < 'x')]"), "mixed types never match");
        JsonValue flags = Json.parse("[{\"on\":true},{\"on\":false}]");
        assertEquals(1, JsonPath.compileLenient("$[?(@.on)]").select(flags).size());
        assertEquals(2, JsonPath.compile("$[?(@.on)]").select(flags).size(), "the standard tests existence");
    }

    @Test
    void invalidPathsAndTheStrictDialect() {
        assertThrows(JsonException.class, () -> JsonPath.compileLenient("$.store.book[?(@.price < ]"));
        assertThrows(JsonException.class, () -> JsonPath.compileLenient("$.store.book['unclosed]"));
        assertThrows(JsonException.class, () -> JsonPath.compileLenient("$.store.book[abc]"));
        assertThrows(JsonException.class, () -> JsonPath.compile("store.book"));
        assertThrows(JsonException.class, () -> JsonPath.compile("$[?@.a =~ 'x']"));
        assertThrows(JsonException.class, () -> JsonPath.compile("$.content-type"));
        assertTrue(JsonPath.compile("$.a[0].b").isSingular());
        assertFalse(JsonPath.compile("$..b").isSingular());
    }
}
