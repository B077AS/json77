# Changelog

All published versions of json77, newest first. Every module (`json77`, `json77-spring-boot-starter`, `json77-jjwt`) is released
with the same version number. json77 is early software (version 0.x): APIs can still change between versions, and this file says when
they do.

The latest version is the one on [Maven Central](https://central.sonatype.com/artifact/io.github.b077as/json77).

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
