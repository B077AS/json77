<h1 align="center">
  <img src=".github/icon.png" alt="json77 icon" width="96"><br>
  json77
</h1>

<h3 align="center">
  JSON for Java.<br>
  Secure by default. Short to use.
</h3>

<p align="center">
  Reading, writing, querying and validating JSON, with no runtime dependencies.<br>
  The Jackson and Gson annotations already on your classes keep working.
</p>

<p align="center">
  <a href="https://central.sonatype.com/artifact/io.github.b077as/json77"><img alt="Maven Central" src="https://img.shields.io/maven-central/v/io.github.b077as/json77?label=Maven%20Central&color=C71A36"></a>
  <img alt="Java 17+" src="https://img.shields.io/badge/Java-17%2B-orange?logo=openjdk&logoColor=white">
  <img alt="Spring Boot 4" src="https://img.shields.io/badge/Spring%20Boot-4-6DB33F?logo=springboot&logoColor=white">
  <img alt="Runtime dependencies: none" src="https://img.shields.io/badge/runtime%20dependencies-0-4F46E5">
  <img alt="JSON: RFC 8259" src="https://img.shields.io/badge/JSON-RFC%208259-1E1B4B">
  <img alt="License: Apache 2.0" src="https://img.shields.io/badge/License-Apache%202.0-blue">
  <img alt="Status: early" src="https://img.shields.io/badge/status-early-E8A200">
</p>

---

```java
String text = Json.write(user);
User user   = Json.read(text, User.class);
```

Java 17+. Licence: [Apache 2.0](LICENSE). Status: early (0.x), see the [changelog](CHANGELOG.md).

## Modules

| Module | What |
|---|---|
| `json77` | The library itself, plain Java |
| `json77-spring-boot-starter` | json77 as the JSON library of Spring Boot 4 |
| `json77-jjwt` | JWT JSON for jjwt |

## Install

Add what you need; the starter and `json77-jjwt` bring `json77` with them.

```xml
<dependency>
    <groupId>io.github.b077as</groupId>
    <artifactId>json77</artifactId>
    <version>0.2.1</version>
</dependency>

<dependency>
    <groupId>io.github.b077as</groupId>
    <artifactId>json77-spring-boot-starter</artifactId>
    <version>0.2.1</version>
</dependency>

<dependency>
    <groupId>io.github.b077as</groupId>
    <artifactId>json77-jjwt</artifactId>
    <version>0.2.1</version>
</dependency>
```

## Quick JSON

Unlike `Map.of`, these keep member order, allow `null`, and accept any Java value.

```java
Json.obj("name", name, "age", 30, "nick", null);          // as many pairs as you like
Json.obj("id", 1).with("tags", Json.arr("a", "b"));       // add more later
Json.template("{name: ?, roles: ['user', ?]}", name, role);
```

`template` works like a prepared statement: arguments are inserted as values, so they cannot change the structure.

## Read and write

```java
record User(String name, int age, LocalDate joined) {}

Json.write(user);                       // {"name":"Ann","age":30,"joined":"2026-01-15"}
Json.writePretty(user);
Json.read(text, User.class);
Json.read(text, new TypeRef<List<User>>() {});
```

Records, classes, enums, collections, maps, `Optional`, arrays, every `java.time` type, `java.util.Date`, `Calendar` and `java.sql` dates work without configuration.

### Coming from Gson

```java
// Gson: new GsonBuilder().setPrettyPrinting().registerTypeAdapter(LocalDateTime.class, ...)...create()
Json77 json = Json77.builder().pretty().include(Inclusion.NON_NULL).build();
```

No date adapters are needed. `NON_NULL` matches Gson's habit of leaving nulls out.

## Coming from Jackson or Gson

The annotations on your classes keep working, without either library having to be present:

| Honoured | |
|---|---|
| Jackson | `@JsonProperty`, `@JsonIgnore`, `@JsonIgnoreProperties`, `@JsonIgnoreType`, `@JsonBackReference`, `@JsonAlias`, `@JsonInclude`, `@JsonFormat`, `@JsonValue`, `@JsonCreator`, `@JsonAnySetter`, `@JsonNaming`, `@JsonTypeInfo` (names only), `@JsonSubTypes`, `@JsonTypeName`, `@JsonEnumDefaultValue`, `@JsonUnwrapped`, `@JsonPropertyOrder` |
| Gson | `@SerializedName`, and `@Expose` with `gsonExposeOnly()` |
| Bean Validation | `@NotNull`, `@NotEmpty`, `@NotBlank`, `@Size`, `@Min`, `@Max`, `@DecimalMin`, `@DecimalMax`, `@Positive`, `@Negative` (and the `OrZero` forms), `@Pattern`, with `checkConstraints()` (see [Defaults and constraints](#defaults-and-constraints)) |

An annotation that changes what is exposed and that json77 cannot honour (`@JsonView`, `@JsonFilter`, `@JsonSerialize`, `@JsonDeserialize`, `@JsonIdentityInfo`, Gson's `@JsonAdapter`, class-name typing...) is an error. It is never silently skipped.

Jackson also writes getters that have no field, such as `isExpired()`. Turn that on with `includeGetters()`.

## DTOs: records and Lombok

Records work as they are. So do Lombok's `@Data`, `@Value`, `@Builder`, `@SuperBuilder`, `@Singular` and the constructor annotations. Where a class has a builder, members missing from the input keep their `@Builder.Default` values.

- The JSON name is the **field** name. For `boolean isAdmin` that is `"isAdmin"`, where Jackson writes `"admin"`.
- Constructor binding (`@Value`, `@AllArgsConstructor`) needs the `-parameters` compiler flag. Spring Boot's Maven parent and Gradle plugin set it for you. Builders and no-argument constructors do not need it.
- A primitive record component missing from the input becomes `0` or `false`. Give it a `@JsonDefault`, or use `failOnMissing()` or `@JsonProperty(required = true)` to reject it instead.
- `failOnMissing()` does not apply to classes built through a builder; their defaults do.

## Configure

A `Json77` is immutable and thread safe: build one and share it.

```java
Json77 json = Json77.builder()
        .naming(NamingStrategy.SNAKE_CASE)
        .include(Inclusion.NON_NULL)
        .lenientDates()          // "2026-12-12 10:00", "12 Dec 2026", epoch numbers...
        .failOnUnknown()
        .limits(Limits.strict())
        .adapter(Money.class, JsonAdapter.asString(Money::toString, Money::parse))
        .pretty()                // or smartPretty(): short arrays stay on one line
        .build();
```

Other switches: `syntax(Syntax.JSONC | Syntax.JSON5)`, `duplicateKeys(...)`, `dates(DateStyle.EPOCH_MILLIS)`, `timeZone(...)`, `failOnMissing()`, `coerceScalars()`, `longsAsStrings()`, `unknownEnumAsNull()`, `caseInsensitiveEnums()`, `checkConstraints()`, `sortKeys()`, `htmlSafe()`, `mixin(Target.class, Mixin.class)`.

Lenient dates never guess day/month order: `03/04/2026` is rejected. Use `@JsonFormat` for such formats.

## Annotations

| Annotation | Effect |
|---|---|
| `@JsonProperty` | name, aliases, required, read-only / write-only; on methods: computed property or setter |
| `@JsonIgnore` | never read and never written, under any name |
| `@JsonSecret` | read normally, written as `******`; `keepLast = 4` writes `******1234` |
| `@JsonDefault` | value for a member the input leaves out, as JSON: `@JsonDefault("20")`, `@JsonDefault("[]")` |
| `@JsonFormat` | date pattern, zone, epoch style, number as string |
| `@JsonInclude` | skip null or empty values |
| `@JsonCreator` | which constructor or factory to use |
| `@JsonAsValue` | represent an object as one value (`UserId` as a string) |
| `@JsonExtras` | collect unknown members in a map |
| `@JsonStrict` | reject unknown members for this class |
| `@JsonOrder` | the order properties are written in |
| `@JsonUnwrapped` | write a nested object's members into this one, optionally with a prefix |
| `@JsonNaming` | naming strategy for this class |
| `@JsonSubTypes`, `@JsonDiscriminator`, `@JsonTypeName` | polymorphism |

### Defaults and constraints

```java
record Signup(@NotBlank @Size(max = 32) String user,
              @Min(13) int age,
              @JsonDefault("\"en\"") String locale) {}

Json77 json = Json77.builder().checkConstraints().build();
json.read("{\"user\":\"ann\",\"age\":30}", Signup.class);   // locale is "en"
json.read("{\"user\":\" \",\"age\":30}", Signup.class);     // JsonBindException: must not be blank at $.user
```

- `@JsonDefault` is JSON text, checked when json77 first meets the class. Every read gets its own copy. With `include(Inclusion.NON_DEFAULT)`, values equal to their default are left out of the output.
- `checkConstraints()` enforces the Bean Validation annotations above on fields, record components and creator parameters, **before** the constructor runs, without the validation API. Messages give the path, never the value. `@Pattern` runs under a step budget.
- It is off by default: a class may carry constraints meant for a later step, such as a `@NotNull` field the server fills in. Constraints of other validation groups, and others such as `@Email`, are left to Bean Validation.

## Polymorphism

A `sealed` type needs no annotations:

```java
sealed interface Shape {}
record Circle(double radius) implements Shape {}
record Square(double side) implements Shape {}

Json.write(new Circle(2));                  // {"type":"Circle","radius":2.0}
Json.read(text, Shape.class);
```

For types that are not sealed, list them with `@JsonSubTypes`. There is deliberately no way to name a Java class in JSON.

### Message envelopes

For `{"type": ..., "payload": ...}` protocols, such as WebSocket messages:

```java
@JsonDiscriminator(content = "payload", names = NamingStrategy.SCREAMING_SNAKE_CASE)
sealed interface Inbound {}
record ChannelJoin(String channel) implements Inbound {}   // "CHANNEL_JOIN"
record Ping() implements Inbound {}                        // payload may be absent or null

Inbound message = Json.read(text, Inbound.class);
if (message instanceof ChannelJoin join) { ... }           // a switch on Java 21
```

## Trees, queries, patches

```java
JsonValue tree = Json.parse(text);
tree.asObject().getArray("users").getObject(0).getString("name");
object.optObject("user").optString("name", "anon");          // never throws
object.get("user").as(User.class);                          // tree to object
tree.at("/users/0/name");                                   // RFC 6901 pointer
JsonPath.compile("$.users[?@.age > 18].name").select(tree); // RFC 9535
JsonPath.compileLenient("users[?(@.name =~ /an.*/i)]");     // the dialect people type
JsonPatch.apply(tree, patch);                               // RFC 6902
JsonPatch.merge(tree, mergePatch);                          // RFC 7386
JsonPatch.diff(before, after);
```

## Streaming and tokenizing

```java
try (Stream<User> users = Json.mapper().streamArray(inputStream, User.class)) { ... } // huge arrays
try (Stream<User> users = Json.mapper().streamLines(inputStream, User.class)) { ... } // NDJSON
```

- `JsonReader` / `JsonWriter`: pull parser and streaming generator.
- `JsonFramer`: cuts asynchronous chunks into complete documents.
- `JsonLexer`: lossless tokens with line and column, comments included, for editors and linters.

## Validation and tools

```java
JsonSchema schema = JsonSchema.compile(schemaText);   // draft 2020-12; 4, 6 and 7 when $schema says so
JsonSchema.builder().olderDrafts().build(tree);       // ...or when you say so
schema.validate(document);                            // list of violations
Json.mapper().schemaFor(User.class);                  // schema from your types

Redactor.defaults().redact(body);                     // mask secrets before logging
Redactor.forType(Login.class).redact(body);           // ...and the @JsonSecret members of Login
JsonInspector.inspect(payload);                       // duplicate keys, unsafe numbers, hidden characters
Json.canonical(document);                             // RFC 8785, for signing and hashing
CsvJson.toCsv(rows);                                  // with spreadsheet formula protection
RecordGenerator.generate(sample, "com.example", "Order"); // Java records from sample JSON
```

## JWT

`json77-jjwt` lets [jjwt](https://github.com/jwtk/jjwt) read and write token JSON with json77. Replace `jjwt-gson` or `jjwt-jackson` with it; jjwt finds it by itself. Signing and verification stay entirely in jjwt.

A token header is parsed before its signature is checked, so tokens are read with `Limits.strict()`, and a repeated claim is rejected.

## Spring Boot 4

Add the starter. Spring MVC, WebFlux, `RestClient` and `WebClient` then use json77, `ProblemDetail` is written per RFC 9457, and Actuator keeps its own output format. No code is needed.

```properties
json77.naming=snake_case
json77.pretty=true
json77.lenient-dates=true
json77.fail-on-unknown=true
json77.include=non_null
json77.include-getters=true
json77.check-constraints=true
json77.case-insensitive-enums=true
json77.limits.max-depth=64
json77.limits.max-document-length=1000000
# json77.enabled=false     goes back to Jackson
```

To register adapters, declare a `Json77BuilderCustomizer` bean. To replace everything, declare your own `Json77` bean.

Tested with Spring Boot 4.2.0. **Spring Boot 3 is not supported**: its HTTP converter APIs are different.

### Before you switch an existing application

Annotations carry over (see above), but check responses before switching:

- Classes are bound by their **fields**. Set `json77.include-getters=true` for computed getters.
- A `boolean isAdmin` field is `"isAdmin"`, where Jackson writes `"admin"`.
- Types that rely on getters for their whole shape, such as Spring Data's `Page`, will look different. Map them to your own record.
- Lazy ORM proxies are not handled. Return DTOs rather than entities.
- Jackson settings made in code or `spring.jackson.*` properties do not apply; use `json77.*`.

## GraalVM native image

A native image must be told which classes are read by reflection. Mark the types you read and write, and list json77 as an
annotation processor; everything they contain (members, type arguments, sealed subtypes) is included.

```java
@JsonReflect
record Order(List<Line> lines, Payment payment) { }
```

```xml
<annotationProcessorPaths>
    <path>
        <groupId>io.github.b077as</groupId>
        <artifactId>json77</artifactId>
        <version>0.2.1</version>
    </path>
</annotationProcessorPaths>
```

Types reached only through `Object`, raw types or subtypes named only at runtime cannot be seen at build time.

## Options from a configuration file

`Json77.builder().settings(map)` takes the builder's options as text (`naming=snake-case`, `limits.max-depth=32`), for
applications and frameworks that are not Spring.

## Security

Strict RFC 8259 input, duplicate keys rejected, resource limits on by default, no class names from input, no reflection into JDK classes, and error messages that never repeat input values. For an endpoint open to anonymous clients, use `Limits.strict()`.

If your Java module is named, let json77 reach your classes: `opens com.example.model to io.github.b077as.json;`

## What is not here

XML, YAML, CBOR and other formats; JWT signing or verification; `$dynamicRef` in JSON Schema; downloading remote schemas.

## Build and test

```
mvn install
mvn -pl json77 test -Dtest=FuzzTest -Djson77.fuzz.rounds=300000
```

The tests include [JSONTestSuite](https://github.com/nst/JSONTestSuite), the [JSONPath compliance suite](https://github.com/jsonpath-standard/jsonpath-compliance-test-suite) and the [JSON Schema test suite](https://github.com/json-schema-org/JSON-Schema-Test-Suite), each under its own license in `json77/src/test/resources/conformance`.
