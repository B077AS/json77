package io.github.b077as.json;

import io.github.b077as.json.bind.DateStyle;
import io.github.b077as.json.bind.Inclusion;
import io.github.b077as.json.bind.JsonAdapter;
import io.github.b077as.json.bind.NamingStrategy;
import io.github.b077as.json.internal.BindConfig;
import io.github.b077as.json.internal.Binder;
import io.github.b077as.json.internal.Canonical;
import io.github.b077as.json.internal.SettingNames;
import io.github.b077as.json.stream.JsonLexer;
import io.github.b077as.json.stream.JsonReader;
import io.github.b077as.json.stream.JsonWriter;
import io.github.b077as.json.stream.Token;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * A configured, immutable, thread-safe JSON mapper. Build one and keep it:
 *
 * <pre>{@code
 * Json77 json = Json77.builder().naming(NamingStrategy.SNAKE_CASE).pretty().build();
 * User user = json.read(body, User.class);
 * String out = json.write(user);
 * }</pre>
 *
 * For the default settings use the static methods of {@link Json}.
 */
public final class Json77 {

    private static final String PLACEHOLDER = "json77:";

    private final ReadOptions readOptions;
    private final WriteOptions writeOptions;
    private final BindConfig config;
    private final Binder binder;

    private Json77(ReadOptions readOptions, WriteOptions writeOptions, BindConfig config) {
        this.readOptions = readOptions;
        this.writeOptions = writeOptions;
        this.config = config.copy();
        this.binder = new Binder(config);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        Builder builder = new Builder(config.copy());
        builder.read = readOptions;
        builder.write = writeOptions;
        return builder;
    }

    public ReadOptions readOptions() {
        return readOptions;
    }

    public WriteOptions writeOptions() {
        return writeOptions;
    }

    // ------------------------------------------------------------------ parsing

    public JsonValue parse(String json) {
        checkLength(json);
        return tree(JsonReader.of(json, readOptions));
    }

    /** UTF-8 bytes. */
    public JsonValue parse(byte[] utf8) {
        return tree(JsonReader.of(utf8, readOptions));
    }

    /** Reads the whole stream, which is left open. */
    public JsonValue parse(InputStream utf8) {
        return tree(JsonReader.of(utf8, readOptions));
    }

    public JsonValue parse(Reader reader) {
        return tree(JsonReader.of(reader, readOptions));
    }

    public JsonValue parse(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            return parse(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Parses every value of an NDJSON / JSON Lines text. */
    public List<JsonValue> parseLines(String text) {
        JsonReader in = JsonReader.of(text, readOptions.withMultipleValues(true));
        List<JsonValue> values = new ArrayList<>();
        while (in.peek() != Token.END_DOCUMENT) {
            values.add(in.readValue());
        }
        return values;
    }

    private void checkLength(String json) {
        if (json.length() > readOptions.limits().maxDocumentLength()) {
            throw new JsonLimitException("document is longer than "
                    + readOptions.limits().maxDocumentLength() + " characters");
        }
    }

    private static JsonValue tree(JsonReader in) {
        JsonValue value = in.readValue();
        in.expectEnd();
        return value;
    }

    // ------------------------------------------------------------------ binding

    public <T> T read(String json, Class<T> type) {
        return convertTree(parse(json), type);
    }

    public <T> T read(String json, TypeRef<T> type) {
        return convertTree(parse(json), type);
    }

    public <T> T read(byte[] utf8, Class<T> type) {
        return convertTree(parse(utf8), type);
    }

    public <T> T read(byte[] utf8, TypeRef<T> type) {
        return convertTree(parse(utf8), type);
    }

    public <T> T read(InputStream utf8, Class<T> type) {
        return convertTree(parse(utf8), type);
    }

    public <T> T read(InputStream utf8, TypeRef<T> type) {
        return convertTree(parse(utf8), type);
    }

    public <T> T read(Path file, Class<T> type) {
        return convertTree(parse(file), type);
    }

    /** For frameworks that hold a {@link Type}. */
    public Object read(byte[] utf8, Type type) {
        return binder.read(parse(utf8), type);
    }

    /** For frameworks that hold a {@link Type}. */
    public Object read(InputStream utf8, Type type) {
        return binder.read(parse(utf8), type);
    }

    /** For frameworks that hold a {@link Type}. */
    public Object read(Reader reader, Type type) {
        return binder.read(parse(reader), type);
    }

    /** Binds an already parsed tree. */
    public Object bind(JsonValue tree, Type type) {
        return binder.read(tree, type);
    }

    /** Converts between shapes, e.g. a {@code Map} to a record, by way of JSON. */
    public <T> T convert(Object value, Class<T> type) {
        return convertTree(toTree(value), type);
    }

    public <T> T convert(Object value, TypeRef<T> type) {
        return convertTree(toTree(value), type);
    }

    @SuppressWarnings("unchecked")
    private <T> T convertTree(JsonValue tree, Class<T> type) {
        Object value = binder.read(tree, type);
        return type.isPrimitive() ? (T) value : type.cast(value);
    }

    @SuppressWarnings("unchecked")
    private <T> T convertTree(JsonValue tree, TypeRef<T> type) {
        return (T) binder.read(tree, type.type());
    }

    // ------------------------------------------------------------------ writing

    /** Turns any supported Java object into a tree. */
    public JsonValue toTree(Object value) {
        if (value instanceof JsonValue json) {
            return json.deepCopy();
        }
        StringBuilder out = new StringBuilder();
        binder.write(value, JsonWriter.of(out, WriteOptions.compact()
                .withAllowNonFinite(writeOptions.allowNonFinite())));
        // Our own output: read it back without the limits meant for untrusted input.
        ReadOptions own = new ReadOptions(writeOptions.allowNonFinite() ? Syntax.JSON5 : Syntax.STRICT,
                DuplicateKeys.REJECT, Limits.large().withMaxDepth(Limits.HARD_MAX_DEPTH), false);
        return tree(JsonReader.of(out.toString(), own));
    }

    public String write(Object value) {
        StringBuilder out = new StringBuilder(outputSizeHint);
        emit(value, out, writeOptions);
        return finish(out);
    }

    /** {@link #write} with indentation, whatever the configuration. */
    public String writePretty(Object value) {
        StringBuilder out = new StringBuilder(outputSizeHint);
        emit(value, out, writeOptions.isPretty() ? writeOptions : writeOptions.withIndent("  "));
        return finish(out);
    }

    /**
     * The length of the last text written, so that the next buffer starts at about the right size
     * instead of doubling its way there. Shared by threads without locking: any value is just a
     * hint. Capped, so one large document does not make the next small one allocate much.
     */
    private int outputSizeHint = 128;
    private static final int MAX_OUTPUT_SIZE_HINT = 256 * 1024;

    private String finish(StringBuilder out) {
        int hint = Math.max(128, Math.min(out.length() + 16, MAX_OUTPUT_SIZE_HINT));
        int previous = outputSizeHint;
        // Written only when it changes by more than a quarter, so that threads sharing this mapper
        // do not keep invalidating each other's cache line.
        if (Math.abs(hint - previous) > previous / 4) {
            outputSizeHint = hint;
        }
        return out.toString();
    }

    /** UTF-8 bytes. */
    public byte[] writeBytes(Object value) {
        return write(value).getBytes(StandardCharsets.UTF_8);
    }

    /** Writes UTF-8 and flushes; the stream is left open. */
    public void write(Object value, OutputStream out) {
        Writer writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
        write(value, writer);
    }

    public void write(Object value, Writer out) {
        emit(value, out, writeOptions);
        try {
            out.flush();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void write(Object value, Path file) {
        try (Writer out = Files.newBufferedWriter(file)) {
            write(value, out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Streams into an existing writer, for custom composition. */
    public void write(Object value, JsonWriter out) {
        binder.write(value, out);
    }

    /** One compact line per item (NDJSON). */
    public String writeLines(Iterable<?> items) {
        StringBuilder out = new StringBuilder();
        WriteOptions compact = writeOptions.withIndent("");
        for (Object item : items) {
            emit(item, out, compact);
            out.append('\n');
        }
        return out.toString();
    }

    private void emit(Object value, Appendable out, WriteOptions options) {
        JsonWriter writer = JsonWriter.of(out, options);
        // Sorting and one-line layout need the whole tree first.
        if (options.sortKeys() || options.isPretty() && options.inlineWidth() > 0) {
            writer.value(toTree(value));
        } else {
            binder.write(value, writer);
        }
    }

    /** RFC 8785 canonical form: the same data always gives the same text. */
    public String canonical(Object value) {
        return Canonical.write(value instanceof JsonValue json ? json : toTree(value));
    }

    /** The JSON Schema of a Java type, following this mapper's names and formats. */
    public JsonObject schemaFor(Type type) {
        return binder.schema(type);
    }

    /**
     * The member names, as this mapper reads and writes them, of the {@code @JsonSecret} properties
     * of a type and of the types it contains. {@link io.github.b077as.json.tools.Redactor#forType} uses
     * them to mask logged JSON.
     */
    public Set<String> secretNames(Type type) {
        return binder.secretNames(type);
    }

    // ------------------------------------------------------------------ streaming

    public JsonReader reader(String json) {
        return JsonReader.of(json, readOptions);
    }

    public JsonReader reader(InputStream utf8) {
        return JsonReader.of(utf8, readOptions);
    }

    public JsonWriter writer(Appendable out) {
        return JsonWriter.of(out, writeOptions);
    }

    /**
     * Lazily binds the elements of a top-level array, so it need not fit in memory. Close the stream
     * (try-with-resources) to close the input.
     */
    public <T> Stream<T> streamArray(InputStream utf8, Class<T> type) {
        return stream(JsonReader.of(utf8, readOptions), type, true);
    }

    /** Lazily binds the values of an NDJSON / JSON Lines input. */
    public <T> Stream<T> streamLines(InputStream utf8, Class<T> type) {
        return stream(JsonReader.of(utf8, readOptions.withMultipleValues(true)), type, false);
    }

    private <T> Stream<T> stream(JsonReader in, Class<T> type, boolean array) {
        Iterator<T> iterator = new Iterator<>() {
            private boolean started;
            private boolean finished;

            @Override
            public boolean hasNext() {
                if (finished) {
                    return false;
                }
                if (array && !started) {
                    in.beginArray();
                    started = true;
                }
                if (array) {
                    if (in.hasNext()) {
                        return true;
                    }
                    in.endArray();
                    in.expectEnd();
                } else if (in.peek() != Token.END_DOCUMENT) {
                    return true;
                }
                finished = true;
                return false;
            }

            @Override
            public T next() {
                if (!hasNext()) {
                    throw new NoSuchElementException();
                }
                return convertTree(in.readValue(), type);
            }
        };
        return StreamSupport.stream(Spliterators.spliteratorUnknownSize(iterator, Spliterator.ORDERED), false)
                .onClose(in::close);
    }

    // ------------------------------------------------------------------ templates

    /**
     * JSON written the way it looks, with {@code ?} where values go. The template may use JSON5, so
     * no quotes need escaping. Arguments are inserted as values, never as text, so they cannot
     * change the structure (think prepared statements):
     *
     * <pre>{@code
     * json.template("{user: ?, roles: ['admin', ?]}", name, extraRole)
     * }</pre>
     */
    public JsonValue template(String template, Object... arguments) {
        Objects.requireNonNull(template, "template");
        Object[] values = arguments == null ? new Object[] {null} : arguments;
        StringBuilder text = new StringBuilder(template.length() + 32);
        int count = 0;
        for (JsonLexer.Lexeme lexeme : JsonLexer.tokenize(template)) {
            if (lexeme.text().equals("?")) {
                // A control character no hand-written template contains marks the slot.
                text.append("\"\\u0001").append(PLACEHOLDER).append(count++).append('"');
            } else {
                text.append(lexeme.text());
            }
        }
        if (count != values.length) {
            throw new JsonException("the template has " + count + " placeholders but " + values.length
                    + " arguments were given");
        }
        JsonReader in = JsonReader.of(text.toString(), ReadOptions.defaults().withSyntax(Syntax.JSON5));
        return fill(tree(in), values);
    }

    private JsonValue fill(JsonValue node, Object[] arguments) {
        if (node instanceof JsonString string) {
            int slot = slot(string.value());
            return slot < 0 || slot >= arguments.length ? node : toTree(arguments[slot]);
        }
        if (node instanceof JsonArray array) {
            JsonArray result = new JsonArray();
            for (JsonValue item : array) {
                result.add(fill(item, arguments));
            }
            return result;
        }
        if (node instanceof JsonObject object) {
            JsonObject result = new JsonObject();
            for (var entry : object) {
                String name = entry.getKey();
                int slot = slot(name);
                if (slot >= 0) {
                    if (!(arguments[slot] instanceof CharSequence key)) {
                        throw new JsonException("a placeholder used as a member name needs a string argument");
                    }
                    name = key.toString();
                }
                if (result.has(name)) {
                    throw new JsonException("the template arguments produce a duplicate member name");
                }
                result.put(name, fill(entry.getValue(), arguments));
            }
            return result;
        }
        return node;
    }

    private static int slot(String text) {
        String prefix = "\u0001" + PLACEHOLDER;
        return text.startsWith(prefix) ? Integer.parseInt(text.substring(prefix.length())) : -1;
    }

    // ------------------------------------------------------------------ builder

    public static final class Builder {

        private final BindConfig config;
        private ReadOptions read = ReadOptions.defaults();
        private WriteOptions write = WriteOptions.compact();

        private Builder() {
            this(new BindConfig());
        }

        private Builder(BindConfig config) {
            this.config = config;
        }

        public Builder syntax(Syntax syntax) {
            read = read.withSyntax(syntax);
            return this;
        }

        public Builder duplicateKeys(DuplicateKeys policy) {
            read = read.withDuplicateKeys(policy);
            return this;
        }

        public Builder limits(Limits limits) {
            read = read.withLimits(limits);
            return this;
        }

        public Builder format(WriteOptions options) {
            write = Objects.requireNonNull(options);
            return this;
        }

        public Builder pretty() {
            write = write.withIndent("  ");
            return this;
        }

        /** Pretty, keeping short arrays and objects on one line. */
        public Builder smartPretty() {
            write = write.withIndent("  ").withInlineWidth(80);
            return this;
        }

        public Builder sortKeys() {
            write = write.withSortKeys(true);
            return this;
        }

        public Builder htmlSafe() {
            write = write.withHtmlSafe(true);
            return this;
        }

        public Builder naming(NamingStrategy naming) {
            config.naming = Objects.requireNonNull(naming);
            return this;
        }

        public Builder dates(DateStyle style) {
            config.dateStyle = style == DateStyle.DEFAULT ? DateStyle.ISO : Objects.requireNonNull(style);
            return this;
        }

        /** Accept the many date formats of {@link io.github.b077as.json.time.JsonDates} and epoch numbers. */
        public Builder lenientDates() {
            config.lenientDates = true;
            return this;
        }

        /** Zone assumed for input without one, and used by patterns. Default UTC. */
        public Builder timeZone(ZoneId zone) {
            config.zone = Objects.requireNonNull(zone);
            return this;
        }

        public Builder include(Inclusion inclusion) {
            config.inclusion = Objects.requireNonNull(inclusion);
            return this;
        }

        public Builder failOnUnknown() {
            config.failOnUnknown = true;
            return this;
        }

        /** Fail when a record or creator parameter is absent (Optional ones excepted). */
        public Builder failOnMissing() {
            config.failOnMissing = true;
            return this;
        }

        /** Accept {@code "5"} for a number, {@code "true"} for a boolean, and numbers for strings. */
        public Builder coerceScalars() {
            config.coerceScalars = true;
            return this;
        }

        /** Write long and BigInteger as strings, so that JavaScript clients keep every digit. */
        public Builder longsAsStrings() {
            config.longsAsStrings = true;
            return this;
        }

        /** Also write the values of public getters that have no field behind them, as Jackson does. */
        public Builder includeGetters() {
            config.includeGetters = true;
            return this;
        }

        /** As Gson's {@code excludeFieldsWithoutExposeAnnotation()}: only {@code @Expose} fields are bound. */
        public Builder gsonExposeOnly() {
            config.gsonExposeOnly = true;
            return this;
        }

        public Builder unknownEnumAsNull() {
            config.unknownEnumAsNull = true;
            return this;
        }

        /** Accept enum values in any letter case: {@code "red"} and {@code "Red"} for {@code RED}. */
        public Builder caseInsensitiveEnums() {
            config.caseInsensitiveEnums = true;
            return this;
        }

        /**
         * Enforce the Jakarta (or javax) Bean Validation constraints of your classes while reading:
         * {@code @NotNull}, {@code @NotEmpty}, {@code @NotBlank}, {@code @Size}, {@code @Min}, {@code @Max},
         * {@code @DecimalMin}, {@code @DecimalMax}, {@code @Positive}, {@code @Negative} (and their
         * {@code OrZero} forms) and {@code @Pattern}, on fields, record components and creator parameters.
         * They are checked before the object is built, without the validation API. Constraints of
         * other groups, and other constraints, are left to Bean Validation.
         */
        public Builder checkConstraints() {
            config.checkConstraints = true;
            return this;
        }

        /**
         * Sets an option from text, for configuration files: the names are those of this builder, with or without
         * dashes ({@code fail-on-unknown}, {@code failOnUnknown}), plus {@code limits.max-depth} and the like. A flag
         * set to {@code false} restores the default. Unknown names are refused, so that a typo cannot pass silently.
         */
        public Builder set(String name, String value) {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(value, "value");
            switch (SettingNames.normalize(name)) {
                case "syntax" -> syntax(SettingNames.constant(name, value, Syntax.values()));
                case "duplicatekeys" -> duplicateKeys(SettingNames.constant(name, value, DuplicateKeys.values()));
                case "naming" -> naming(SettingNames.constant(name, value, NamingStrategy.values()));
                case "datestyle", "dates" -> dates(SettingNames.constant(name, value, DateStyle.values()));
                case "timezone" -> timeZone(ZoneId.of(value.strip()));
                case "include" -> include(SettingNames.constant(name, value, Inclusion.values()));
                case "pretty" -> write = write.withIndent(SettingNames.flag(name, value) ? "  " : WriteOptions.compact().indent());
                case "sortkeys" -> write = write.withSortKeys(SettingNames.flag(name, value));
                case "htmlsafe" -> write = write.withHtmlSafe(SettingNames.flag(name, value));
                case "lenientdates" -> config.lenientDates = SettingNames.flag(name, value);
                case "failonunknown" -> config.failOnUnknown = SettingNames.flag(name, value);
                case "failonmissing" -> config.failOnMissing = SettingNames.flag(name, value);
                case "coercescalars" -> config.coerceScalars = SettingNames.flag(name, value);
                case "longsasstrings" -> config.longsAsStrings = SettingNames.flag(name, value);
                case "includegetters" -> config.includeGetters = SettingNames.flag(name, value);
                case "gsonexposeonly" -> config.gsonExposeOnly = SettingNames.flag(name, value);
                case "unknownenumasnull" -> config.unknownEnumAsNull = SettingNames.flag(name, value);
                case "caseinsensitiveenums" -> config.caseInsensitiveEnums = SettingNames.flag(name, value);
                case "checkconstraints" -> config.checkConstraints = SettingNames.flag(name, value);
                case "limits.maxdepth" -> limits(read.limits().withMaxDepth(count(name, value)));
                case "limits.maxdocumentlength" -> limits(read.limits().withMaxDocumentLength(SettingNames.number(name, value)));
                case "limits.maxstringlength" -> limits(read.limits().withMaxStringLength(count(name, value)));
                case "limits.maxnamelength" -> limits(read.limits().withMaxNameLength(count(name, value)));
                case "limits.maxnumberlength" -> limits(read.limits().withMaxNumberLength(count(name, value)));
                case "limits.maxnumberexponent" -> limits(read.limits().withMaxNumberExponent(count(name, value)));
                case "limits.maxentries" -> limits(read.limits().withMaxEntries(count(name, value)));
                case "limits.maxvalues" -> limits(read.limits().withMaxValues(SettingNames.number(name, value)));
                default -> throw new IllegalArgumentException("unknown json setting: " + name);
            }
            return this;
        }

        /** {@link #set} for every entry. */
        public Builder settings(Map<String, String> settings) {
            settings.forEach(this::set);
            return this;
        }

        private static int count(String name, String value) {
            return Math.toIntExact(SettingNames.number(name, value));
        }

        public <T> Builder adapter(Class<T> type, JsonAdapter<T> adapter) {
            config.adapters.put(Objects.requireNonNull(type), Objects.requireNonNull(adapter));
            return this;
        }

        /** Applies the annotations of {@code mixin} to a class you cannot edit. */
        public Builder mixin(Class<?> target, Class<?> mixin) {
            config.mixins.put(Objects.requireNonNull(target), Objects.requireNonNull(mixin));
            return this;
        }

        public Json77 build() {
            return new Json77(read, write, config);
        }
    }
}
