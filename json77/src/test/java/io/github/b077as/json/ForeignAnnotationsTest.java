package io.github.b077as.json;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonBackReference;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonEnumDefaultValue;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonIgnoreType;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonManagedReference;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.annotation.JsonValue;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.annotations.Expose;
import com.google.gson.annotations.SerializedName;
import lombok.Builder;
import lombok.Value;
import lombok.extern.jackson.Jacksonized;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.annotation.JsonNaming;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Classes annotated for Jackson or Gson must keep behaving, above all hiding what they hid. */
class ForeignAnnotationsTest {

    private static final JsonMapper JACKSON = JsonMapper.shared();

    /** Json77 and Jackson must write the same document. */
    private static void sameAsJackson(Object value) {
        assertEquals(Json.parse(JACKSON.writeValueAsString(value)), Json.parse(Json.write(value)));
    }

    static class Server {
        public String secretKey = "do-not-send";
    }

    static class Channel {
        @JsonProperty("channel_id")
        public String id = "c1";
        @JsonIgnore
        public Server server = new Server();
        @JsonInclude(JsonInclude.Include.NON_NULL)
        public String topic;
        @JsonFormat(pattern = "dd/MM/yyyy")
        public LocalDate created = LocalDate.of(2026, 3, 4);
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        public String owner = "me";
        @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
        public String password = "pw";
        @JsonAlias({"title", "label"})
        public String name = "general";
    }

    @Test
    void jacksonPropertyAnnotations() {
        Channel channel = new Channel();
        sameAsJackson(channel);
        assertFalse(Json.write(channel).contains("do-not-send"));
        Channel read = Json.read("{\"channel_id\":\"c2\",\"server\":{\"secretKey\":\"x\"},\"owner\":\"evil\","
                + "\"label\":\"l\",\"password\":\"p\"}", Channel.class);
        assertEquals("c2", read.id);
        assertEquals("do-not-send", read.server.secretKey);
        assertEquals("me", read.owner);
        assertEquals("l", read.name);
        assertEquals("p", read.password);
    }

    @JsonIgnoreProperties(value = {"internal", "hidden"}, ignoreUnknown = true)
    static class Base {
        public String internal = "i";
    }

    static class Derived extends Base {
        public String hidden = "h";
        public String shown = "s";
    }

    @JsonIgnoreType
    static class Credentials {
        public String token = "t";
    }

    static class Holder {
        public Credentials credentials = new Credentials();
        public int n = 1;
    }

    static class Parent {
        public String name = "p";
        @JsonManagedReference
        public List<Kid> kids = new ArrayList<>();
    }

    static class Kid {
        public String name = "k";
        @JsonBackReference
        public Parent parent;
    }

    @Test
    void jacksonClassAnnotationsAndBackReferences() {
        sameAsJackson(new Derived());
        assertEquals("{\"shown\":\"s\"}", Json.write(new Derived()));
        // ignoreUnknown = true wins over a mapper that fails on unknown members.
        Json.builder().failOnUnknown().build().read("{\"nope\":1,\"internal\":\"x\"}", Derived.class);
        sameAsJackson(new Holder());
        Parent parent = new Parent();
        Kid kid = new Kid();
        kid.parent = parent;
        parent.kids.add(kid);
        sameAsJackson(parent);
    }

    enum Kind {
        @JsonProperty("text-channel") TEXT,
        @SerializedName(value = "voice", alternate = "audio") VOICE,
        @JsonEnumDefaultValue OTHER
    }

    enum Code {
        A(1), B(2);

        @JsonValue
        final int number;

        Code(int number) {
            this.number = number;
        }
    }

    static final class Id {
        private final String value;

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        Id(String value) {
            this.value = value;
        }

        @JsonValue
        String value() {
            return value;
        }
    }

    record Mixed(Kind kind, Code code, Id id) {
    }

    @Test
    void enumsValuesAndCreators() {
        assertEquals("[\"text-channel\",\"voice\",\"OTHER\"]", Json.write(Kind.values()));
        assertEquals(Kind.VOICE, Json.read("\"audio\"", Kind.class));
        assertEquals(Kind.OTHER, Json.read("\"something-new\"", Kind.class));
        assertEquals("[1,2]", Json.write(Code.values()));
        assertEquals(Code.B, Json.read("2", Code.class));
        Mixed mixed = Json.read("{\"kind\":\"voice\",\"code\":1,\"id\":\"abc\"}", Mixed.class);
        assertEquals("abc", mixed.id().value);
        assertEquals("{\"kind\":\"voice\",\"code\":1,\"id\":\"abc\"}", Json.write(mixed));
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy.class)
    record Snake(String firstName) {
    }

    @Value
    @Builder
    @Jacksonized
    static class Jacksonised {
        @JsonProperty("user_name")
        String userName;
        @Builder.Default
        int retries = 3;
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "kind")
    @JsonSubTypes({@JsonSubTypes.Type(value = Dog.class, name = "dog"), @JsonSubTypes.Type(value = Cat.class,
            names = {"cat", "feline"})})
    interface Pet {
    }

    record Dog(String bark) implements Pet {
    }

    record Cat(int lives) implements Pet {
    }

    record Owner(Pet pet) {
    }

    @Test
    void namingBuildersAndTypeInfo() {
        sameAsJackson(new Snake("a"));
        Jacksonised built = Json.read("{\"user_name\":\"u\"}", Jacksonised.class);
        assertEquals("u", built.getUserName());
        assertEquals(3, built.getRetries());
        sameAsJackson(built);
        sameAsJackson(new Owner(new Dog("woof")));
        assertEquals(new Cat(9), Json.read("{\"pet\":{\"kind\":\"feline\",\"lives\":9}}", Owner.class).pet());
    }

    @JsonTypeInfo(use = JsonTypeInfo.Id.CLASS)
    interface Dangerous {
    }

    static class Unwraps {
        public String name = "u";
        @JsonUnwrapped(prefix = "server_")
        public Server server = new Server();
    }

    static class Serialised {
        @tools.jackson.databind.annotation.JsonSerialize(using = tools.jackson.databind.ser.std.ToStringSerializer.class)
        public Long id = 1L;
    }

    @Test
    void jacksonUnwrappedAndPropertyOrderAreHonoured() {
        sameAsJackson(new Unwraps());
        assertEquals("{\"name\":\"u\",\"server_secretKey\":\"do-not-send\"}", Json.write(new Unwraps()));
        assertEquals("k", Json.read("{\"server_secretKey\":\"k\"}", Unwraps.class).server.secretKey);
        assertEquals(Json.write(new Ordered()), JACKSON.writeValueAsString(new Ordered()));
    }

    @JsonPropertyOrder(value = {"c"}, alphabetic = true)
    static class Ordered {
        public int b = 2;
        public int c = 3;
        public int a = 1;
    }

    /** What cannot be honoured is refused, never silently dropped. */
    @Test
    void unsupportedAnnotationsFailLoudly() {
        record Holds(Dangerous d) {
        }
        assertThrows(JsonBindException.class, () -> Json.read("{\"d\":{\"@class\":\"java.io.File\"}}", Holds.class));
        assertThrows(JsonBindException.class, () -> Json.write(new Serialised()));
    }

    static class Token {
        public int uses = 2;

        public boolean isExpired() {
            return uses > 1;
        }

        @JsonIgnore
        public String getSecret() {
            return "s";
        }
    }

    @Test
    void computedGettersAreOptIn() {
        assertEquals("{\"uses\":2}", Json.write(new Token()));
        Json77 json = Json.builder().includeGetters().build();
        assertEquals(Json.parse(JACKSON.writeValueAsString(new Token())), Json.parse(json.write(new Token())));
        assertEquals(2, json.read("{\"uses\":2,\"expired\":false}", Token.class).uses);
    }

    static class Exposed {
        @Expose
        String both = "b";
        @Expose(serialize = false)
        String inOnly;
        String hidden = "h";
        @Expose
        @SerializedName("renamed")
        Integer other = 5;
    }

    @Test
    void gsonAnnotations() {
        Gson gson = new GsonBuilder().excludeFieldsWithoutExposeAnnotation().create();
        Json77 json = Json.builder().gsonExposeOnly().build();
        assertEquals(gson.toJson(new Exposed()), json.write(new Exposed()));
        Exposed read = json.read("{\"inOnly\":\"x\",\"hidden\":\"y\",\"renamed\":7}", Exposed.class);
        assertEquals("x", read.inOnly);
        assertEquals("h", read.hidden);
        assertEquals(7, read.other);
        // Without the option Gson ignores @Expose, and so does json77.
        Exposed plain = Json.read("{\"hidden\":\"y\"}", Exposed.class);
        assertEquals("y", plain.hidden);
        assertNull(plain.inOnly);
    }
}
