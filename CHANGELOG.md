# Changelog

All published versions of json77, newest first. Every module (`json77`, `json77-spring-boot-starter`, `json77-jjwt`) is released
with the same version number. json77 is early software (version 0.x): APIs can still change between versions, and this file says when
they do.

The latest version is the one on [Maven Central](https://central.sonatype.com/artifact/io.github.b077as/json77).

## 0.2.1 - 2026-12-22

### Fixed
- **Annotations on interfaces more than one level up were ignored.** Only the interfaces a class names directly were read, so
  `@JsonIgnore` or `@JsonSecret` on a method of an interface that one of those extends had no effect, and the value was
  written. All superinterfaces are read now. If you relied on such an annotation being ignored (a `@JsonProperty` there
  now adds or renames a member, and two different names for one member are refused), check the output of those types.

## 0.2.0 - 2026-12-21

### Added
- **GraalVM native images.** Types marked `@JsonReflect`, and everything they contain, are
  written to the image's reachability metadata at build time by a processor in the `json77` jar. Frameworks that know their types can call `NativeHints`
  directly. The processor also warns when a named module does not open a package to json77.
- **Options from text**: `Json77.builder().set("fail-on-unknown", "true")` and `settings(Map)`, with the builder's own
  names plus `limits.*`. Unknown names are refused.
- **`TypeRef.of(List.class, User.class)`** builds a generic type without an anonymous class, and `Json77.read(byte[], Type)`
  joins the other reads that take a `Type`.
- **`@JsonDefault`**: the value of a member the input leaves out, written as JSON (`@JsonDefault("20")`). Gives records
  and constructors defaults; optionally also replaces `null`. Checked when the class is first used; shown in schemas.
- **`Inclusion.NON_DEFAULT`**: leaves out values that reading would give back anyway (equal to their `@JsonDefault`,
  or empty, or `0`/`false` in a primitive). Jackson's `@JsonInclude(NON_DEFAULT)` now maps to it instead of failing.
- **`checkConstraints()`** (`json77.check-constraints`): enforces Bean Validation's `@NotNull`, `@NotEmpty`,
  `@NotBlank`, `@Size`, `@Min`, `@Max`, `@DecimalMin`, `@DecimalMax`, `@Positive`, `@Negative` (and `OrZero`) and
  `@Pattern` while reading, before the constructor runs, without depending on the validation API. Off by default.
  Schemas from `schemaFor` then include the bounds.
- **`@JsonSecret(keepLast = 4)`** writes `******1234`; values shorter than twice that are masked entirely.
- **`Redactor.forType(type)`** and `Json77.secretNames(type)`: mask a type's `@JsonSecret` members in logged JSON.
- **`@JsonOrder`**, and Jackson's `@JsonPropertyOrder` is now honoured.
- **`@JsonUnwrapped`**, with prefix and suffix. Jackson's `@JsonUnwrapped` is now honoured instead of refused. Name
  clashes and cycles are errors when the class is first used.
- **`caseInsensitiveEnums()`** (`json77.case-insensitive-enums`): enum values are accepted in any letter case.

### Changed
- **Faster.** Writing objects is about 20-30% faster, reading them about 10-15% faster, and a small document takes
  40% less time to read. Parsed trees take less memory: objects of up to 16 members no longer use a hash map.
  No change in what is accepted, rejected or written.
- `JsonObject.names()` and `asMap()` are documented as read-only views that follow later changes, as they already
  were.

## 0.1.0 - 2026-12-12

First release.

### Added
- **Reading and writing.** Records, classes, enums, collections and `java.time` types without configuration; a `Json77` builder for
  naming, inclusion, dates, adapters, mixins and limits.
- **Quick JSON.** `Json.obj`, `Json.arr` and `Json.template`.
- **Migration.** Jackson and Gson annotations on your classes are honoured.
- **Secure defaults.** Strict RFC 8259 input, duplicate keys rejected, resource limits, no class names from input.
- **Polymorphism.** `sealed` types, explicit subtype lists and message envelopes.
- **Trees and queries.** JSON Pointer, JSONPath (RFC 9535), JSON Patch and Merge Patch.
- **Streaming.** Pull reader, writer, chunk framer and lossless lexer.
- **JSON Schema** validation and generation, redaction, inspection, canonical JSON, CSV and record generation.
- **Spring Boot 4 starter** and **jjwt** support.
