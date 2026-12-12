package io.github.b077as.json;

import io.github.b077as.json.annotation.JsonAsValue;
import io.github.b077as.json.annotation.JsonCreator;
import io.github.b077as.json.annotation.JsonDiscriminator;
import io.github.b077as.json.annotation.JsonExtras;
import io.github.b077as.json.annotation.JsonFormat;
import io.github.b077as.json.annotation.JsonInclude;
import io.github.b077as.json.annotation.JsonNaming;
import io.github.b077as.json.annotation.JsonProperty;
import io.github.b077as.json.annotation.JsonStrict;
import io.github.b077as.json.annotation.JsonSubTypes;
import io.github.b077as.json.annotation.JsonTypeName;
import io.github.b077as.json.bind.DateStyle;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.JsonAdapter;
import io.github.b077as.json.bind.NamingStrategy;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.Calendar;
import java.util.Currency;
import java.util.Date;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.GregorianCalendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BindingTest {

    enum Color {
        RED, @JsonProperty(value = "verde", aliases = "green") GREEN, BLUE
    }

    enum Status {
        ON(1), OFF(0);

        private final int code;

        Status(int code) {
            this.code = code;
        }

        @JsonAsValue
        int code() {
            return code;
        }
    }

    record Scalars(boolean a, byte b, short c, int d, long e, float f, double g, char h, String i, Integer j,
                   BigDecimal k, BigInteger l, AtomicLong m) {
    }

    record Containers(List<String> list, Set<Integer> set, TreeSet<String> sorted, ArrayDeque<Integer> deque,
                      Map<String, List<Integer>> map, TreeMap<Integer, String> intKeys,
                      EnumMap<Color, Integer> byColor, EnumSet<Color> colors, int[][] grid, List<String>[] arrays,
                      Optional<String> some, Optional<String> none, OptionalInt number, Object anything) {
    }

    record Jdk(UUID id, URI uri, Locale locale, Currency currency, ZoneId zone, byte[] bytes, char[] chars) {
    }

    record Dates(Instant instant, LocalDate date, LocalDateTime local, LocalTime time, OffsetDateTime offset,
                 OffsetTime offsetTime, ZonedDateTime zoned, Year year, YearMonth yearMonth, MonthDay monthDay,
                 Duration duration, Period period, Date legacy, java.sql.Date sqlDate, java.sql.Time sqlTime,
                 Timestamp timestamp, ZoneOffset zoneOffset) {
    }

    private static <T> T roundTrip(T value, Class<T> type) {
        return Json.read(Json.write(value), type);
    }

    @Test
    void scalars() {
        Scalars value = new Scalars(true, (byte) -1, (short) 300, 70000, Long.MAX_VALUE, 0.1f, 1e300, 'é', "s", null,
                new BigDecimal("12345678901234567890.123456789"), new BigInteger("123456789012345678901234567890"),
                new AtomicLong(5));
        String json = Json.write(value);
        Scalars back = Json.read(json, Scalars.class);
        assertEquals(json, Json.write(back));
        assertEquals(value.k(), back.k());
        assertEquals(value.f(), back.f());
        assertTrue(json.contains("\"f\":0.1,"), json);
    }

    @Test
    void containersAndGenerics() {
        String json = "{\"list\":[\"a\"],\"set\":[3,3,4],\"sorted\":[\"b\",\"a\"],\"deque\":[1,2],"
                + "\"map\":{\"k\":[1]},\"intKeys\":{\"10\":\"ten\",\"2\":\"two\"},\"byColor\":{\"verde\":1},"
                + "\"colors\":[\"RED\",\"green\"],\"grid\":[[1],[2,3]],\"arrays\":[[\"x\"]],\"some\":\"v\","
                + "\"none\":null,\"number\":5,\"anything\":{\"n\":1,\"big\":12345678901,\"d\":1.5,\"l\":[true,null]}}";
        Containers c = Json.read(json, Containers.class);
        assertEquals(Set.of(3, 4), c.set());
        assertEquals("a", c.sorted().first());
        assertEquals("two", c.intKeys().firstEntry().getValue());
        assertEquals(1, c.byColor().get(Color.GREEN));
        assertEquals(EnumSet.of(Color.RED, Color.GREEN), c.colors());
        assertEquals(3, c.grid()[1][1]);
        assertEquals("x", c.arrays()[0].get(0));
        assertEquals(Optional.of("v"), c.some());
        assertEquals(Optional.empty(), c.none());
        Map<?, ?> anything = (Map<?, ?>) c.anything();
        assertEquals(Integer.valueOf(1), anything.get("n"));
        assertEquals(Long.valueOf(12345678901L), anything.get("big"));
        assertEquals(Double.valueOf(1.5), anything.get("d"));
        assertEquals(Json.parse(Json.write(c)), Json.parse(Json.write(roundTrip(c, Containers.class))));
    }

    @Test
    void topLevelGenericsAndConvert() {
        List<Map<String, Color>> list = Json.read("[{\"a\":\"RED\"}]", new TypeRef<List<Map<String, Color>>>() {
        });
        assertEquals(Color.RED, list.get(0).get("a"));
        Point point = Json.convert(Map.of("x", 1, "y", 2), Point.class);
        assertEquals(new Point(1, 2), point);
        assertEquals(1, Json.convert(point, new TypeRef<Map<String, Integer>>() {
        }).get("x"));
    }

    record Point(int x, int y) {
    }

    record Page<T>(List<T> items, int total) {
    }

    static class Box<T> {
        T content;
    }

    static class PointBox extends Box<Point> {
        String label;
    }

    @Test
    void genericClassesKeepTheirElementTypes() {
        Page<Point> page = Json.read("{\"items\":[{\"x\":1,\"y\":2}],\"total\":1}", new TypeRef<Page<Point>>() {
        });
        assertEquals(new Point(1, 2), page.items().get(0));
        PointBox box = Json.read("{\"content\":{\"x\":3,\"y\":4},\"label\":\"l\"}", PointBox.class);
        assertEquals(new Point(3, 4), box.content);
        Box<List<Point>> nested = Json.read("{\"content\":[{\"x\":5,\"y\":6}]}", new TypeRef<Box<List<Point>>>() {
        });
        assertEquals(new Point(5, 6), nested.content.get(0));
    }

    @Test
    void jdkValueTypes() {
        Jdk value = new Jdk(UUID.randomUUID(), URI.create("urn:x:1"), Locale.ITALY, Currency.getInstance("EUR"),
                ZoneId.of("Europe/Rome"), new byte[] {0, 1, -1}, "pw".toCharArray());
        Jdk back = roundTrip(value, Jdk.class);
        assertEquals(value.id(), back.id());
        assertEquals(value.locale(), back.locale());
        assertEquals(value.zone(), back.zone());
        assertArrayEquals(value.bytes(), back.bytes());
        assertArrayEquals(value.chars(), back.chars());
        assertThrows(JsonBindException.class, () -> Json.read("{\"id\":\"1-1-1-1-1\"}", Jdk.class));
    }

    @Test
    void everyDateTypeRoundTrips() {
        Instant now = Instant.parse("2026-12-12T10:15:30.123Z");
        Dates value = new Dates(now, LocalDate.of(2026, 12, 12), LocalDateTime.of(2026, 12, 12, 10, 0),
                LocalTime.of(10, 0), OffsetDateTime.ofInstant(now, ZoneOffset.ofHours(1)),
                OffsetTime.of(10, 0, 0, 0, ZoneOffset.UTC), ZonedDateTime.ofInstant(now, ZoneId.of("Europe/Rome")),
                Year.of(2026), YearMonth.of(2026, 12), MonthDay.of(12, 12), Duration.ofSeconds(90),
                Period.ofDays(3), Date.from(now), java.sql.Date.valueOf("2026-12-12"),
                java.sql.Time.valueOf("10:15:30"), Timestamp.from(now), ZoneOffset.ofHours(2));
        String json = Json.write(value);
        assertEquals(value, Json.read(json, Dates.class), json);
        assertTrue(json.contains("\"local\":\"2026-12-12T10:00:00\""), json);
        assertTrue(json.contains("\"zoned\":\"2026-12-12T11:15:30.123+01:00[Europe/Rome]\""), json);
    }

    record When(Instant at) {
    }

    @Test
    void epochStylesAndCalendar() {
        Instant at = Instant.parse("2026-12-12T10:15:30.500Z");
        for (DateStyle style : new DateStyle[] {DateStyle.EPOCH_MILLIS, DateStyle.EPOCH_SECONDS}) {
            Json77 json = Json.builder().dates(style).build();
            String text = json.write(new When(at));
            assertEquals(at, json.read(text, When.class).at(), text);
        }
        assertEquals("{\"at\":1797070530.5}",
                Json.builder().dates(DateStyle.EPOCH_SECONDS).build().write(new When(at)));
        Calendar calendar = GregorianCalendar.from(ZonedDateTime.parse("2026-12-12T10:00:00+01:00"));
        Calendar back = Json.read(Json.write(calendar), Calendar.class);
        assertEquals(calendar.getTimeInMillis(), back.getTimeInMillis());
    }

    @Test
    void lenientDatesUnderstandManyShapesButNeverGuess() {
        Json77 lenient = Json.builder().lenientDates().build();
        Instant expected = Instant.parse("2026-12-12T10:15:30Z");
        for (String text : List.of("2026-12-12T10:15:30Z", "2026-12-12 10:15:30", "2026/12/12 10:15:30",
                "20261212T101530Z", "2026-12-12T11:15:30+01:00", "2026-12-12T11:15:30+0100",
                "Sat, 12 Dec 2026 10:15:30 GMT", "2026-12-12 10:15:30 UTC")) {
            assertEquals(expected, lenient.read("{\"at\":\"" + text + "\"}", When.class).at(), text);
        }
        for (String number : List.of("1797070530", "1797070530000", "1797070530000000", "1797070530000000000")) {
            assertEquals(expected, lenient.read("{\"at\":" + number + "}", When.class).at(), number);
        }
        record Day(LocalDate on) {
        }
        for (String text : List.of("2026-12-12", "2026/12/12", "20261212", "12 Dec 2026", "December 12, 2026",
                "12-dec-2026")) {
            assertEquals(LocalDate.of(2026, 12, 12), lenient.read("{\"on\":\"" + text + "\"}", Day.class).on(), text);
        }
        for (String bad : List.of("03/04/2026", "12-12-2026", "2026-02-30", "2026-13-01", "yesterday",
                "2026-12-12T10:00")) {
            assertThrows(JsonBindException.class, () -> lenient.read("{\"on\":\"" + bad + "\"}", Day.class), bad);
        }
        assertThrows(JsonBindException.class, () -> Json.read("{\"on\":\"12 Dec 2026\"}", Day.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"at\":1797070530}", When.class));
    }

    record Formatted(@JsonFormat(pattern = "dd/MM/uuuu") LocalDate birthday,
                     @JsonFormat(pattern = "uuuu-MM-dd HH:mm", zone = "Europe/Rome") Instant at,
                     @JsonFormat(date = DateStyle.EPOCH_MILLIS) Instant millis,
                     @JsonFormat(asString = true) long id,
                     @JsonFormat(pattern = "dd.MM.uuuu") List<LocalDate> holidays) {
    }

    @Test
    void perPropertyFormats() {
        Formatted value = new Formatted(LocalDate.of(1990, 3, 4), Instant.parse("2026-12-12T10:00:00Z"),
                Instant.ofEpochMilli(5), 9007199254740993L, List.of(LocalDate.of(2026, 12, 25)));
        String json = Json.write(value);
        assertEquals("{\"birthday\":\"04/03/1990\",\"at\":\"2026-12-12 11:00\",\"millis\":5,"
                + "\"id\":\"9007199254740993\",\"holidays\":[\"25.12.2026\"]}", json);
        assertEquals(value, Json.read(json, Formatted.class));
    }

    sealed interface Pet {
    }

    record Dog(String name, boolean barks) implements Pet {
    }

    @JsonTypeName("kitty")
    record Cat(String name) implements Pet {
    }

    @JsonDiscriminator("kind")
    sealed interface Vehicle {
    }

    sealed interface Motor extends Vehicle {
    }

    record Car(int wheels) implements Motor {
    }

    record Bike() implements Vehicle {
    }

    @JsonSubTypes({@JsonSubTypes.Type(value = Email.class, name = "email"), @JsonSubTypes.Type(Sms.class)})
    interface Notice {
    }

    record Email(String to) implements Notice {
    }

    static final class Sms implements Notice {
        String number;
    }

    record Owner(Pet pet, List<Vehicle> garage, Notice notice) {
    }

    @Test
    void sealedAndListedHierarchies() {
        Owner owner = new Owner(new Cat("Tom"), List.of(new Car(4), new Bike()), new Email("a@b"));
        String json = Json.write(owner);
        assertEquals("{\"pet\":{\"type\":\"kitty\",\"name\":\"Tom\"},\"garage\":[{\"kind\":\"Car\",\"wheels\":4},"
                + "{\"kind\":\"Bike\"}],\"notice\":{\"type\":\"email\",\"to\":\"a@b\"}}", json);
        assertEquals(owner, Json.read(json, Owner.class));
        assertEquals(new Dog("Rex", true), Json.read("{\"name\":\"Rex\",\"barks\":true,\"type\":\"Dog\"}", Pet.class));
        assertEquals(new Car(2), Json.read("{\"kind\":\"Car\",\"wheels\":2}", Motor.class));
        assertEquals(new Car(2), Json.read("{\"wheels\":2}", Car.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"name\":\"x\"}", Pet.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"type\":\"Dog\",\"name\":\"x\"}", Cat.class));
        // Elements of a raw list still carry their type, so they can be read back.
        assertEquals("[{\"type\":\"kitty\",\"name\":\"a\"}]", Json.write(List.of(new Cat("a"))));
    }

    record UserId(@JsonAsValue String value) {
    }

    static final class Temperature {
        private final double celsius;

        private Temperature(double celsius) {
            this.celsius = celsius;
        }

        @JsonCreator
        static Temperature of(@JsonProperty("degrees") double degrees) {
            return new Temperature(degrees);
        }

        @JsonProperty("degrees")
        double celsius() {
            return celsius;
        }
    }

    static final class Immutable {
        private final String name;
        private final List<Integer> values;

        Immutable(String name, List<Integer> values) {
            this.name = name;
            this.values = values;
        }
    }

    static final class Bean {
        private String name;
        private int writes;
        private final String version = "1";

        @JsonProperty
        String getName() {
            return name;
        }

        @JsonProperty
        void setName(String value) {
            name = value;
            writes++;
        }

        @JsonProperty("shout")
        String shout() {
            return name.toUpperCase(Locale.ROOT);
        }
    }

    @Test
    void creatorsValuesAndAccessors() {
        record Ref(UserId id, Map<String, UserId> byName) {
        }
        String json = "{\"id\":\"u1\",\"byName\":{\"a\":\"u2\"}}";
        Ref ref = Json.read(json, Ref.class);
        assertEquals("u1", ref.id().value());
        assertEquals(json, Json.write(ref));

        assertEquals(21.5, Json.read("{\"degrees\":21.5}", Temperature.class).celsius);
        assertEquals("{\"degrees\":2.0}", Json.write(Temperature.of(2)));

        Immutable immutable = Json.read("{\"name\":\"n\",\"values\":[1]}", Immutable.class);
        assertEquals("n", immutable.name);
        assertEquals(List.of(1), immutable.values);

        Bean bean = Json.read("{\"name\":\"ann\",\"version\":\"1\",\"shout\":\"ignored\"}", Bean.class);
        assertEquals(1, bean.writes);
        assertEquals("{\"name\":\"ann\",\"writes\":1,\"version\":\"1\",\"shout\":\"ANN\"}", Json.write(bean));
        assertThrows(JsonBindException.class, () -> Json.read("{\"version\":\"2\"}", Bean.class));
    }

    @JsonNaming(NamingStrategy.SNAKE_CASE)
    record Snake(String firstName, int userID, @JsonProperty(value = "EMail", aliases = {"mail", "e-mail"})
                 String email) {
    }

    @Test
    void namingAndAliases() {
        Snake value = new Snake("a", 1, "x@y");
        assertEquals("{\"first_name\":\"a\",\"user_id\":1,\"EMail\":\"x@y\"}", Json.write(value));
        assertEquals(value, Json.read("{\"first_name\":\"a\",\"user_id\":1,\"e-mail\":\"x@y\"}", Snake.class));
        assertThrows(JsonBindException.class,
                () -> Json.read("{\"EMail\":\"a\",\"mail\":\"b\"}", Snake.class));
        assertEquals("{\"first-name\":\"a\"}", Json.builder().naming(NamingStrategy.KEBAB_CASE).build()
                .write(new Object() {
                    final String firstName = "a";
                }));
        assertEquals("parse_HTTP_Server".toLowerCase(Locale.ROOT),
                NamingStrategy.SNAKE_CASE.translate("parseHTTPServer"));
    }

    @JsonInclude(Inclusion.NON_EMPTY)
    record Sparse(String a, List<String> b, Optional<String> c, int d) {
    }

    @JsonStrict
    record Strict(int a) {
    }

    record Required(@JsonProperty(required = true) String id, int count, Optional<String> note) {
    }

    static final class Extras {
        int known;
        @JsonExtras
        Map<String, Integer> rest = new LinkedHashMap<>();
    }

    record RecordExtras(int known, @JsonExtras Map<String, Object> rest) {
    }

    @Test
    void inclusionStrictnessRequiredAndExtras() {
        assertEquals("{\"d\":0}", Json.write(new Sparse(null, List.of(), Optional.empty(), 0)));
        assertEquals("{\"a\":null}", Json.write(Json.obj("a", null)));
        record Nullable(String a, String b) {
        }
        assertEquals("{\"b\":\"\"}",
                Json.builder().include(Inclusion.NON_NULL).build().write(new Nullable(null, "")));

        assertThrows(JsonBindException.class, () -> Json.read("{\"a\":1,\"b\":2}", Strict.class));
        record Loose(int a) {
        }
        assertEquals(1, Json.read("{\"a\":1,\"b\":2}", Loose.class).a());
        assertThrows(JsonBindException.class,
                () -> Json.builder().failOnUnknown().build().read("{\"a\":1,\"b\":2}", Loose.class));

        assertEquals("x", Json.read("{\"id\":\"x\"}", Required.class).id());
        assertThrows(JsonBindException.class, () -> Json.read("{}", Required.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"id\":null}", Required.class));
        Json77 complete = Json.builder().failOnMissing().build();
        assertThrows(JsonBindException.class, () -> complete.read("{\"id\":\"x\"}", Required.class));
        complete.read("{\"id\":\"x\",\"count\":1}", Required.class);

        Extras extras = Json.read("{\"known\":1,\"z\":2}", Extras.class);
        assertEquals(Map.of("z", 2), extras.rest);
        assertEquals("{\"known\":1,\"z\":2}", Json.write(extras));
        RecordExtras recordExtras = Json.read("{\"known\":1,\"q\":[1]}", RecordExtras.class);
        assertEquals("{\"known\":1,\"q\":[1]}", Json.write(recordExtras));
        extras.rest.put("known", 9);
        assertThrows(JsonBindException.class, () -> Json.write(extras));
    }

    record Money(BigDecimal amount, String currency) {
    }

    record Price(Money price) {
    }

    static final class ThirdParty {
        String internalName = "n";
        String apiKey = "k";
    }

    abstract static class ThirdPartyMixin {
        @JsonProperty("name")
        String internalName;
        @io.github.b077as.json.annotation.JsonIgnore
        String apiKey;
    }

    @Test
    void adaptersAndMixins() {
        Json77 json = Json.builder()
                .adapter(Money.class, JsonAdapter.asString(m -> m.amount() + " " + m.currency(),
                        s -> new Money(new BigDecimal(s.split(" ")[0]), s.split(" ")[1])))
                .mixin(ThirdParty.class, ThirdPartyMixin.class)
                .build();
        Price price = new Price(new Money(new BigDecimal("9.90"), "EUR"));
        assertEquals("{\"price\":\"9.90 EUR\"}", json.write(price));
        assertEquals(price, json.read("{\"price\":\"9.90 EUR\"}", Price.class));
        assertThrows(JsonBindException.class, () -> json.read("{\"price\":\"oops\"}", Price.class));
        assertEquals("{\"name\":\"n\"}", json.write(new ThirdParty()));
    }

    @Test
    void enumsLongsAndCoercion() {
        record Choice(Color color, Status status) {
        }
        String json = Json.write(new Choice(Color.GREEN, Status.ON));
        assertEquals("{\"color\":\"verde\",\"status\":1}", json);
        assertEquals(new Choice(Color.GREEN, Status.ON), Json.read(json, Choice.class));
        assertThrows(JsonBindException.class, () -> Json.read("{\"color\":\"PINK\"}", Choice.class));
        assertNull(Json.builder().unknownEnumAsNull().build().read("{\"color\":\"PINK\"}", Choice.class).color());
        assertEquals("[\"9007199254740993\"]",
                Json.builder().longsAsStrings().build().write(List.of(9007199254740993L)));
        record Loose(int n, boolean b, String s) {
        }
        Loose loose = Json.builder().coerceScalars().build()
                .read("{\"n\":\"5\",\"b\":\"true\",\"s\":1.50}", Loose.class);
        assertEquals(new Loose(5, true, "1.50"), loose);
    }

    @Test
    void errorsSayWhere() {
        record Item(int price) {
        }
        record Cart(List<Item> items) {
        }
        JsonBindException error = assertThrows(JsonBindException.class,
                () -> Json.read("{\"items\":[{\"price\":1},{\"price\":\"x\"}]}", Cart.class));
        assertEquals("$.items[1].price", error.path());
    }
}
