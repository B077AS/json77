package io.github.b077as.json;

import io.github.b077as.json.annotation.JsonDefault;
import io.github.b077as.json.annotation.JsonOrder;
import io.github.b077as.json.annotation.JsonProperty;
import io.github.b077as.json.annotation.JsonSecret;
import io.github.b077as.json.annotation.JsonUnwrapped;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.NamingStrategy;
import io.github.b077as.json.tools.Redactor;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnnotationTest {

    // ================================================================== @JsonDefault

    record Settings(@JsonDefault("20") int pageSize,
                    @JsonDefault("\"en\"") String locale,
                    @JsonDefault("[\"a\"]") List<String> tags,
                    int plain) {
    }

    @Test
    void missingMembersTakeTheirDefaults() {
        Settings settings = Json.read("{}", Settings.class);
        assertEquals(new Settings(20, "en", List.of("a"), 0), settings);
        assertEquals(new Settings(5, "it", List.of(), 1),
                Json.read("{\"pageSize\":5,\"locale\":\"it\",\"tags\":[],\"plain\":1}", Settings.class));
    }

    @Test
    void everyReadGetsItsOwnCopyOfADefault() {
        Settings first = Json.read("{}", Settings.class);
        Settings second = Json.read("{}", Settings.class);
        assertNotSame(first.tags(), second.tags());
        first.tags().add("changed");
        assertEquals(List.of("a"), Json.read("{}", Settings.class).tags());
    }

    @Test
    void anExplicitNullIsKeptUnlessOnNullIsSet() {
        record Nulls(@JsonDefault("\"x\"") String kept, @JsonDefault(value = "\"x\"", onNull = true) String replaced) {
        }
        Nulls nulls = Json.read("{\"kept\":null,\"replaced\":null}", Nulls.class);
        assertNull(nulls.kept());
        assertEquals("x", nulls.replaced());
    }

    static class Bean {
        @JsonDefault("3")
        public int retries;
        @JsonDefault("{\"pageSize\":1}")
        public Settings settings;
    }

    @Test
    void defaultsWorkForClassesAndNestedObjects() {
        Bean bean = Json.read("{}", Bean.class);
        assertEquals(3, bean.retries);
        assertEquals(new Settings(1, "en", List.of("a"), 0), bean.settings);
    }

    @Test
    void aDefaultCountsAsPresentForFailOnMissing() {
        Json77 json = Json.builder().failOnMissing().build();
        record Strict(@JsonDefault("1") int a) {
        }
        assertEquals(new Strict(1), json.read("{}", Strict.class));
    }

    record BadJson(@JsonDefault("{oops") String text) {
    }

    record WrongType(@JsonDefault("\"twenty\"") int count) {
    }

    record NullPrimitive(@JsonDefault("null") int count) {
    }

    record RequiredAndDefault(@JsonProperty(required = true) @JsonDefault("1") int count) {
    }

    @Test
    void aBadDefaultFailsOnFirstUseOfTheClass() {
        assertThrows(JsonBindException.class, () -> Json.write(new BadJson("x")));
        JsonBindException wrong = assertThrows(JsonBindException.class, () -> Json.write(new WrongType(1)));
        assertTrue(wrong.getMessage().contains("@JsonDefault of 'count'"), wrong.getMessage());
        assertThrows(JsonBindException.class, () -> Json.read("{\"count\":1}", NullPrimitive.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"count\":1}", RequiredAndDefault.class));
        // Still refused the second time: the broken model is not kept.
        assertThrows(JsonBindException.class, () -> Json.write(new WrongType(1)));
    }

    record Node(String name, @JsonDefault("{\"name\":\"child\"}") Node next) {
    }

    @Test
    void defaultsThatContainThemselvesAreBounded() {
        JsonBindException error = assertThrows(JsonBindException.class, () -> Json.read("{}", Node.class));
        assertTrue(error.getMessage().contains("nest"), error.getMessage());
    }

    record Page(@JsonDefault("20") int size, @JsonDefault("\"en\"") String locale, int offset, String query,
                List<String> tags) {
    }

    @Test
    void nonDefaultLeavesOutWhatReadingGivesBack() {
        Json77 json = Json.builder().include(Inclusion.NON_DEFAULT).build();
        assertEquals("{}", json.write(new Page(20, "en", 0, null, List.of())));
        Page changed = new Page(0, null, 3, "q", List.of("t"));
        String text = json.write(changed);
        assertEquals("{\"size\":0,\"locale\":null,\"offset\":3,\"query\":\"q\",\"tags\":[\"t\"]}", text);
        assertEquals(changed, json.read(text, Page.class));
        assertEquals(new Page(20, "en", 0, null, null), json.read(json.write(new Page(20, "en", 0, null, null)),
                Page.class));
    }

    @Test
    void schemasShowDefaults() {
        JsonObject schema = Json.mapper().schemaFor(Settings.class).getObject("$defs").getObject("Settings");
        assertEquals(20, schema.getObject("properties").getObject("pageSize").getInt("default"));
        assertEquals(Json.arr("plain"), schema.getArray("required"));
    }

    // ================================================================== constraints

    private static final Json77 CHECKED = Json.builder().checkConstraints().build();

    record Signup(@NotBlank @Size(max = 8) String user,
                  @Min(13) @Max(130) int age,
                  @Pattern(regexp = "[a-z]+") String code,
                  @NotEmpty List<String> roles,
                  @Positive @DecimalMax(value = "100.5", inclusive = false) BigDecimal score,
                  @Email String email) {
    }

    private static final String VALID = "{\"user\":\"ann\",\"age\":30,\"code\":\"abc\",\"roles\":[\"r\"],"
            + "\"score\":1,\"email\":\"anything\"}";

    private static String failure(String member, String value) {
        JsonObject input = Json.parse(VALID).asObject();
        input.put(member, Json.parse(value));
        return assertThrows(JsonBindException.class, () -> CHECKED.read(input.toString(), Signup.class)).getMessage();
    }

    @Test
    void constraintsAreCheckedWhenAskedFor() {
        CHECKED.read(VALID, Signup.class);
        assertEquals("must not be blank at $.user", failure("user", "\"  \""));
        assertEquals("must have at most 8 characters at $.user", failure("user", "\"secret-text\""));
        assertEquals("must be at least 13 at $.age", failure("age", "12"));
        assertEquals("must be at most 130 at $.age", failure("age", "131"));
        assertEquals("must match the pattern of this property at $.code", failure("code", "\"ABC\""));
        assertEquals("must not be empty at $.roles", failure("roles", "[]"));
        assertEquals("must be greater than 0 at $.score", failure("score", "0"));
        assertEquals("must be less than 100.5 at $.score", failure("score", "100.5"));
        // Without the switch, nothing is checked.
        Json.read(VALID.replace("\"ann\"", "\"  \""), Signup.class);
    }

    @Test
    void constraintMessagesNeverRepeatTheValue() {
        assertFalse(failure("user", "\"evil-value\"").contains("evil"));
        assertFalse(failure("code", "\"EVIL\"").contains("EVIL"));
    }

    record Required(@NotNull String name, @Size(min = 1) List<String> tags) {
    }

    record Nick(@NotNull Optional<String> nick) {
    }

    @Test
    void absentMembersAreCheckedAsTheyWillBe() {
        assertEquals("must not be null at $.name",
                assertThrows(JsonBindException.class, () -> CHECKED.read("{}", Required.class)).getMessage());
        // An absent list is null, which @Size accepts.
        assertEquals(new Required("n", null), CHECKED.read("{\"name\":\"n\"}", Required.class));
        // As in Hibernate Validator, a constraint on an Optional applies to its content.
        assertThrows(JsonBindException.class, () -> CHECKED.read("{}", Nick.class));
        assertEquals(new Nick(Optional.of("n")), CHECKED.read("{\"nick\":\"n\"}", Nick.class));
    }

    static class Initialised {
        @NotNull
        public String name = "set by the class";
        @NotNull
        public String other;
    }

    @Test
    void absentFieldsAreCheckedAfterConstruction() {
        JsonBindException error = assertThrows(JsonBindException.class,
                () -> CHECKED.read("{\"name\":null}", Initialised.class));
        assertEquals("must not be null at $.name", error.getMessage());
        error = assertThrows(JsonBindException.class, () -> CHECKED.read("{}", Initialised.class));
        assertEquals("must not be null at $.other", error.getMessage());
        assertEquals("set by the class", CHECKED.read("{\"other\":\"o\"}", Initialised.class).name);
    }

    interface Admin {
    }

    record Grouped(@NotNull(groups = Admin.class) String onlyForAdmins,
                   @NotNull(groups = jakarta.validation.groups.Default.class) String always) {
    }

    @Test
    void onlyTheDefaultGroupIsEnforced() {
        assertEquals(new Grouped(null, "a"), CHECKED.read("{\"always\":\"a\"}", Grouped.class));
        assertThrows(JsonBindException.class, () -> CHECKED.read("{}", Grouped.class));
    }

    record Misplaced(@Size(max = 2) int number) {
    }

    @Test
    void aConstraintOnTheWrongTypeIsAnError() {
        JsonBindException error = assertThrows(JsonBindException.class,
                () -> CHECKED.read("{\"number\":1}", Misplaced.class));
        assertTrue(error.getMessage().contains("@Size does not apply"), error.getMessage());
        Json.read("{\"number\":1}", Misplaced.class);
    }

    @Test
    void schemasShowConstraints() {
        JsonObject properties = CHECKED.schemaFor(Signup.class).getObject("$defs").getObject("Signup")
                .getObject("properties");
        assertEquals(8, properties.getObject("user").getInt("maxLength"));
        assertEquals(13, properties.getObject("age").getInt("minimum"));
        assertEquals(1, properties.getObject("roles").getInt("minItems"));
        assertEquals(0, properties.getObject("score").getInt("exclusiveMinimum"));
    }

    // ================================================================== @JsonSecret(keepLast)

    record Card(@JsonSecret(keepLast = 4) String number, @JsonSecret(keepLast = 4) String pin,
                @JsonSecret(keepLast = 2) long account, @JsonSecret String cvv) {
    }

    @Test
    void secretsCanShowTheirLastCharacters() {
        assertEquals("{\"number\":\"******1111\",\"pin\":\"******\",\"account\":\"******89\",\"cvv\":\"******\"}",
                Json.write(new Card("4111111111111111", "1234", 123456789L, "999")));
        // Counted in code points, never splitting a surrogate pair.
        assertEquals("{\"number\":\"******😀😀😀😀\",\"pin\":null,"
                        + "\"account\":\"******\",\"cvv\":null}",
                Json.write(new Card("abcd😀😀😀😀", null, 1, null)));
    }

    // ================================================================== Redactor.forType

    record Credentials(String user, @JsonSecret @JsonProperty(aliases = "pass") String passphrase) {
    }

    record Login(String device, Credentials primary, List<Card> cards,
                 @JsonUnwrapped(prefix = "backup_") Credentials backup) {
    }

    @Test
    void redactorsFollowTheSecretsOfATypeAndWhatItContains() {
        assertEquals(java.util.Set.of("passphrase", "pass", "number", "pin", "account", "cvv",
                "backup_passphrase", "backup_pass"), Json.mapper().secretNames(Login.class));
        JsonValue body = Json.parse("{\"device\":\"d\",\"primary\":{\"user\":\"u\",\"passphrase\":\"p\"},"
                + "\"cards\":[{\"number\":\"4111\"}],\"backup_passphrase\":\"b\",\"pass\":\"x\"}");
        assertEquals("{\"device\":\"d\",\"primary\":{\"user\":\"u\",\"passphrase\":\"******\"},"
                        + "\"cards\":[{\"number\":\"******\"}],\"backup_passphrase\":\"******\",\"pass\":\"******\"}",
                Redactor.forType(Login.class).redact(body).toString());
        Json77 snake = Json.builder().naming(NamingStrategy.SNAKE_CASE).build();
        record Keys(@JsonSecret String apiKey) {
        }
        assertTrue(Redactor.forType(snake, Keys.class).isSensitive("api_key"));
        assertTrue(Redactor.forType(Login.class).isSensitive("password"), "the defaults still apply");
    }

    // ================================================================== @JsonOrder

    @JsonOrder({"id", "name"})
    record User(String name, String email, long id) {
    }

    @JsonOrder("missing")
    record BadOrder(String name) {
    }

    @Test
    void jsonOrderPutsNamedPropertiesFirst() {
        assertEquals("{\"id\":1,\"name\":\"n\",\"email\":\"e\"}", Json.write(new User("n", "e", 1)));
        assertThrows(JsonBindException.class, () -> Json.write(new BadOrder("n")));
    }

    // ================================================================== enums in any case

    enum Color { RED, DARK_BLUE }

    enum Clash { Red, RED }

    record Paint(Color color) {
    }

    @Test
    void enumsCanBeReadInAnyCase() {
        Json77 json = Json.builder().caseInsensitiveEnums().build();
        assertEquals(new Paint(Color.DARK_BLUE), json.read("{\"color\":\"dark_blue\"}", Paint.class));
        assertEquals(new Paint(Color.RED), json.read("{\"color\":\"Red\"}", Paint.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"color\":\"red\"}", Paint.class));
        assertEquals("{\"color\":\"RED\"}", json.write(new Paint(Color.RED)));
        assertThrows(JsonBindException.class, () -> json.read("\"red\"", Clash.class));
        assertEquals(Clash.Red, Json.read("\"Red\"", Clash.class));
        // Two spellings of one key are one key twice.
        assertThrows(JsonBindException.class, () -> json.read("{\"red\":1,\"RED\":2}",
                new TypeRef<EnumMap<Color, Integer>>() {
                }));
    }

    // ================================================================== @JsonUnwrapped

    record Address(String street, String city) {
    }

    record Person(String name, @JsonUnwrapped Address home, @JsonUnwrapped(prefix = "work_") Address work) {
    }

    @Test
    void unwrappedObjectsAreWrittenAndReadInline() {
        Person person = new Person("Ann", new Address("Main", "Rome"), new Address("Side", "Milan"));
        String text = Json.write(person);
        assertEquals("{\"name\":\"Ann\",\"street\":\"Main\",\"city\":\"Rome\",\"work_street\":\"Side\","
                + "\"work_city\":\"Milan\"}", text);
        assertEquals(person, Json.read(text, Person.class));
        assertEquals("{\"name\":\"Ann\"}", Json.write(new Person("Ann", null, null)));
        assertEquals(new Person("Ann", null, new Address(null, "Milan")),
                Json.read("{\"name\":\"Ann\",\"work_city\":\"Milan\"}", Person.class));
    }

    record Outer(@JsonUnwrapped(prefix = "p_") Person person) {
    }

    @Test
    void unwrappingNests() {
        Outer outer = new Outer(new Person("A", new Address("s", "c"), null));
        String text = Json.write(outer);
        assertEquals("{\"p_name\":\"A\",\"p_street\":\"s\",\"p_city\":\"c\"}", text);
        assertEquals(outer, Json.read(text, Outer.class));
    }

    @Test
    void unknownMembersAreStillUnknown() {
        Json77 strict = Json.builder().failOnUnknown().build();
        assertThrows(JsonBindException.class, () -> strict.read("{\"home\":{\"street\":\"x\"}}", Person.class));
        assertThrows(JsonBindException.class, () -> strict.read("{\"work_name\":\"x\"}", Person.class));
    }

    record Clashing(String city, @JsonUnwrapped Address address) {
    }

    record SelfUnwrapping(String name, @JsonUnwrapped SelfUnwrapping inner) {
    }

    sealed interface Shape permits Circle {
    }

    record Circle(double radius) implements Shape {
    }

    record Polymorphic(@JsonUnwrapped Shape shape) {
    }

    record Listed(@JsonUnwrapped List<String> items) {
    }

    @Test
    void unwrappingThatCannotWorkIsRefused() {
        assertThrows(JsonBindException.class, () -> Json.write(new Clashing("c", null)));
        assertThrows(JsonBindException.class, () -> Json.write(new SelfUnwrapping("n", null)));
        assertThrows(JsonBindException.class, () -> Json.write(new Polymorphic(new Circle(1))));
        assertThrows(JsonBindException.class, () -> Json.write(new Listed(List.of())));
    }

    @Test
    void unwrappedMembersAreChecked() {
        record Limited(@Size(max = 3) String street) {
        }
        record Holder(@JsonUnwrapped(prefix = "a_") Limited address) {
        }
        assertThrows(JsonBindException.class, () -> CHECKED.read("{\"a_street\":\"long\"}", Holder.class));
        assertEquals(new Holder(new Limited("abc")), CHECKED.read("{\"a_street\":\"abc\"}", Holder.class));
    }

    @Test
    void schemasShowUnwrappedMembersInline() {
        JsonObject properties = Json.mapper().schemaFor(Person.class).getObject("$defs").getObject("Person")
                .getObject("properties");
        assertEquals(List.of("name", "street", "city", "work_street", "work_city"),
                new ArrayList<>(properties.names()));
    }

    @Test
    void unwrappedValuesInMapsAndListsStillWork() {
        Map<String, Person> people = Map.of("a", new Person("A", null, null));
        assertEquals("{\"a\":{\"name\":\"A\"}}", Json.write(people));
    }
}
