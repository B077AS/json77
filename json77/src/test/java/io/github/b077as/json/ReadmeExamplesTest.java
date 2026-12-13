package io.github.b077as.json;

import io.github.b077as.json.annotation.JsonDefault;
import io.github.b077as.json.annotation.JsonFormat;
import io.github.b077as.json.annotation.JsonIgnore;
import io.github.b077as.json.annotation.JsonProperty;
import io.github.b077as.json.annotation.JsonSecret;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.JsonAdapter;
import io.github.b077as.json.bind.NamingStrategy;
import io.github.b077as.json.query.JsonPatch;
import io.github.b077as.json.query.JsonPath;
import io.github.b077as.json.schema.JsonSchema;
import io.github.b077as.json.tools.JsonInspector;
import io.github.b077as.json.tools.RecordGenerator;
import io.github.b077as.json.tools.Redactor;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every example in the README, so that the README cannot promise what does not work. */
class ReadmeExamplesTest {

    record User(String name, int age, LocalDate joined) {
    }

    record Account(@JsonProperty("user_name") String name,
                   @JsonIgnore String passwordHash,
                   @JsonSecret String apiKey,
                   @JsonFormat(pattern = "dd/MM/uuuu") LocalDate birthday) {
    }

    sealed interface Shape {
    }

    record Circle(double radius) implements Shape {
    }

    record Square(double side) implements Shape {
    }

    record Money(String text) {
        static Money parse(String text) {
            return new Money(text);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    @Test
    void readingAndWriting() {
        String text = Json.write(new User("Ann", 30, LocalDate.of(2026, 1, 15)));
        assertEquals("{\"name\":\"Ann\",\"age\":30,\"joined\":\"2026-01-15\"}", text);
        User user = Json.read(text, User.class);
        List<User> users = Json.read("[" + text + "]", new TypeRef<List<User>>() {
        });
        assertEquals(user, users.get(0));
        assertTrue(Json.writePretty(user).contains("\n  \"name\": \"Ann\""));
    }

    @Test
    void quickJson() {
        String name = "Ann";
        JsonObject a = Json.obj("name", name, "age", 30, "nick", null);
        JsonObject b = Json.obj("id", 1).with("tags", Json.arr("a", "b"));
        JsonValue c = Json.template("{name: ?, roles: ['user', ?]}", name, "admin");
        assertEquals("{\"name\":\"Ann\",\"age\":30,\"nick\":null}", a.toString());
        assertEquals("{\"id\":1,\"tags\":[\"a\",\"b\"]}", b.toString());
        assertEquals("{\"name\":\"Ann\",\"roles\":[\"user\",\"admin\"]}", c.toString());
    }

    @Test
    void trees() {
        JsonValue tree = Json.parse("{\"users\":[{\"name\":\"Ann\"}]}");
        String name = tree.asObject().getArray("users").getObject(0).getString("name");
        assertEquals("Ann", name);
        assertEquals("Ann", tree.at("/users/0/name").orElseThrow().asString());
        assertEquals(List.of(JsonValue.of("Ann")), JsonPath.compile("$.users[*].name").select(tree));
        JsonValue changed = JsonPatch.apply(tree,
                Json.parse("[{\"op\":\"replace\",\"path\":\"/users/0/name\",\"value\":\"Bo\"}]"));
        assertEquals(1, JsonPatch.diff(tree, changed).size());
        JsonPatch.merge(tree, Json.obj("users", null));
    }

    @Test
    void configurationAndAnnotations() {
        Json77 json = Json77.builder()
                .naming(NamingStrategy.SNAKE_CASE)
                .include(Inclusion.NON_NULL)
                .lenientDates()
                .failOnUnknown()
                .limits(Limits.strict())
                .adapter(Money.class, JsonAdapter.asString(Money::toString, Money::parse))
                .pretty()
                .build();
        assertEquals("\"9 EUR\"", json.write(new Money("9 EUR")));

        Account account = new Account("ann", "hash", "key", LocalDate.of(1990, 3, 4));
        assertEquals("{\"user_name\":\"ann\",\"apiKey\":\"******\",\"birthday\":\"04/03/1990\"}",
                Json.write(account));
    }

    record Signup(@NotBlank @Size(max = 32) String user,
                  @Min(13) int age,
                  @JsonDefault("\"en\"") String locale) {
    }

    record Login(String user, @JsonSecret String recovery) {
    }

    @Test
    void defaultsConstraintsAndRedaction() {
        Json77 json = Json77.builder().checkConstraints().build();
        assertEquals(new Signup("ann", 30, "en"), json.read("{\"user\":\"ann\",\"age\":30}", Signup.class));
        JsonBindException error = assertThrows(JsonBindException.class,
                () -> json.read("{\"user\":\" \",\"age\":30}", Signup.class));
        assertEquals("must not be blank at $.user", error.getMessage());
        JsonValue body = Json.obj("user", "ann", "recovery", "x");
        assertEquals("{\"user\":\"ann\",\"recovery\":\"******\"}",
                Redactor.forType(Login.class).redact(body).toString());
    }

    @Test
    void polymorphism() {
        String text = Json.write(new Circle(2));
        assertEquals("{\"type\":\"Circle\",\"radius\":2.0}", text);
        assertEquals(new Circle(2), Json.read(text, Shape.class));
    }

    @Test
    void streaming() {
        InputStream in = new ByteArrayInputStream(
                "[{\"name\":\"a\",\"age\":1},{\"name\":\"b\",\"age\":2}]".getBytes());
        try (Stream<User> users = Json.mapper().streamArray(in, User.class)) {
            assertEquals(3, users.mapToInt(User::age).sum());
        }
    }

    @Test
    void schemaAndTools() {
        JsonSchema schema = JsonSchema.compile(
                "{\"type\":\"object\",\"required\":[\"name\"],\"properties\":{\"name\":{\"type\":\"string\"}}}");
        assertEquals("(document): missing member 'name'", schema.validate(Json.obj()).get(0).toString());
        Json.mapper().schemaFor(User.class);
        Redactor.defaults().redact(Json.obj("password", "x"));
        JsonInspector.inspect("{\"a\":1,\"a\":2}");
        Json.canonical(Json.obj("b", 1, "a", 2));
        RecordGenerator.generate(Json.obj("id", 1), "com.example", "Order");
    }

    @io.github.b077as.json.annotation.JsonDiscriminator(content = "payload", names = NamingStrategy.SCREAMING_SNAKE_CASE)
    sealed interface Inbound {
    }

    record ChannelJoin(String channel) implements Inbound {
    }

    record Ping() implements Inbound {
    }

    @Test
    void envelopesTreesAndLenientPaths() {
        Inbound message = Json.read("{\"type\":\"CHANNEL_JOIN\",\"payload\":{\"channel\":\"a\"}}", Inbound.class);
        assertEquals(new ChannelJoin("a"), message);
        assertEquals(new Ping(), Json.read("{\"type\":\"PING\"}", Inbound.class));

        JsonObject object = Json.obj("user", Json.obj("name", "Ann", "age", 3, "joined", "2026-01-01"));
        assertEquals("anon", object.optObject("nobody").optString("name", "anon"));
        assertEquals("Ann", object.get("user").as(User.class).name());
        JsonPath.compileLenient("users[?(@.name =~ /an.*/i)]");
        JsonSchema.builder().olderDrafts().build(Json.parse("{\"items\":[{}]}"));
    }

    @Test
    void oneMapperCanBeSharedBetweenThreads() {
        Json77 json = Json77.builder().build();
        IntStream.range(0, 4000).parallel().forEach(i -> {
            User user = new User("u" + i, i, LocalDate.ofEpochDay(i));
            assertEquals(user, json.read(json.write(user), User.class));
            Shape shape = i % 2 == 0 ? new Circle(i) : new Square(i);
            assertEquals(shape, json.read(json.write(shape), Shape.class));
        });
    }
}
