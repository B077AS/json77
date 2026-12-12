package io.github.b077as.json.stream;

import io.github.b077as.json.DuplicateKeys;
import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonBool;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonLimitException;
import io.github.b077as.json.JsonNull;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonParseException;
import io.github.b077as.json.JsonString;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.Limits;
import io.github.b077as.json.ReadOptions;
import io.github.b077as.json.Syntax;

import java.io.ByteArrayInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Pull parser: the one and only JSON grammar implementation in json77. Trees, data binding, the
 * Spring integration and the async framer all end up here, so every {@link Limits limit} and every
 * strictness rule applies to all of them alike.
 *
 * <pre>{@code
 * try (JsonReader in = JsonReader.of(stream)) {
 *     in.beginArray();
 *     while (in.hasNext()) {
 *         JsonValue item = in.readValue();
 *     }
 *     in.endArray();
 *     in.expectEnd();
 * }
 * }</pre>
 *
 * Instances are not thread safe.
 */
public final class JsonReader implements Closeable {

    private static final int BUFFER_SIZE = 8192;

    private static final int EMPTY_DOCUMENT = 0;
    private static final int NONEMPTY_DOCUMENT = 1;
    private static final int EMPTY_ARRAY = 2;
    private static final int NONEMPTY_ARRAY = 3;
    private static final int EMPTY_OBJECT = 4;
    private static final int NONEMPTY_OBJECT = 5;
    private static final int DANGLING_NAME = 6;

    private final ReadOptions options;
    private final Limits limits;
    private final Syntax syntax;
    private final Reader in;

    private final char[] buffer;
    private int position;
    private int end;
    /** Characters that were in the buffer before the current content. */
    private long discarded;
    private boolean endOfInput;
    private boolean started;
    private int line = 1;
    private long lineStart;

    private int[] scopes = new int[32];
    private String[] names = new String[32];
    private int[] indexes = new int[32];
    private int[] counts = new int[32];
    @SuppressWarnings({"unchecked", "rawtypes"})
    private Set<String>[] seenNames = new Set[32];
    private int depth;

    private Token peeked;
    private String scalar;
    private long values;
    private long documentStart;

    /** {@code length} is how many characters the input has at most, or -1 if that is unknown. */
    private JsonReader(Reader in, ReadOptions options, long length) {
        this.in = Objects.requireNonNull(in, "input");
        this.options = Objects.requireNonNull(options, "options");
        this.limits = options.limits();
        this.syntax = options.syntax();
        // A short input gets a buffer of its own size. At least 1, or read() would keep returning 0.
        this.buffer = new char[length < 0 ? BUFFER_SIZE : (int) Math.max(1, Math.min(BUFFER_SIZE, length))];
    }

    public static JsonReader of(String json) {
        return of(json, ReadOptions.defaults());
    }

    public static JsonReader of(String json, ReadOptions options) {
        return new JsonReader(new StringReader(json), options, json.length());
    }

    public static JsonReader of(Reader reader, ReadOptions options) {
        return new JsonReader(reader, options, -1);
    }

    /** UTF-8 input. Malformed byte sequences are rejected, never replaced. */
    public static JsonReader of(InputStream stream, ReadOptions options) {
        return utf8(stream, options, -1);
    }

    public static JsonReader of(byte[] utf8, ReadOptions options) {
        // UTF-8 never has more characters than bytes.
        return utf8(new ByteArrayInputStream(utf8), options, utf8.length);
    }

    private static JsonReader utf8(InputStream stream, ReadOptions options, long length) {
        return new JsonReader(new InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)), options, length);
    }

    // ------------------------------------------------------------------ input

    private int current() {
        if (position == end && !fill()) {
            return -1;
        }
        return buffer[position];
    }

    private boolean fill() {
        if (endOfInput) {
            return false;
        }
        discarded += end;
        position = 0;
        end = 0;
        try {
            int read = 0;
            while (read == 0) {
                read = in.read(buffer, 0, buffer.length);
            }
            if (read < 0) {
                endOfInput = true;
                return false;
            }
            end = read;
        } catch (CharacterCodingException e) {
            throw error("input is not valid UTF-8");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        // One document: everything read counts. A stream of documents: only what was consumed for this one,
        // because the buffer may already hold later records.
        long length = options.multipleValues() ? discarded - documentStart : discarded + end;
        if (length > limits.maxDocumentLength()) {
            throw limit("document is longer than " + limits.maxDocumentLength() + " characters");
        }
        return true;
    }

    /** Characters consumed so far. */
    public long offset() {
        return discarded + position;
    }

    public int line() {
        return line;
    }

    public int column() {
        return (int) (offset() - lineStart) + 1;
    }

    private void newLine() {
        line++;
        lineStart = offset();
    }

    private static boolean isJson5Space(int c) {
        return c == 0x0B || c == 0x0C || c == 0x00A0 || c == 0x2028 || c == 0x2029 || c == 0xFEFF
                || c > 0x7F && Character.getType(c) == Character.SPACE_SEPARATOR;
    }

    /** Skips blanks and comments and returns the next character without consuming it. */
    private int skipWhitespace() {
        while (true) {
            int c = current();
            if (c == ' ' || c == '\t' || c == '\r') {
                position++;
            } else if (c == '\n') {
                position++;
                newLine();
            } else if (c == '/' && syntax.allowsComments()) {
                position++;
                skipComment();
            } else if (syntax == Syntax.JSON5 && c >= 0 && isJson5Space(c)) {
                position++;
                if (c == 0x2028 || c == 0x2029) {
                    newLine();
                }
            } else {
                return c;
            }
        }
    }

    private void skipComment() {
        int c = current();
        if (c == '/') {
            while (c >= 0 && c != '\n' && c != '\r' && c != 0x2028 && c != 0x2029) {
                position++;
                c = current();
            }
        } else if (c == '*') {
            position++;
            boolean star = false;
            while (true) {
                c = current();
                if (c < 0) {
                    throw error("unterminated comment");
                }
                position++;
                if (star && c == '/') {
                    return;
                }
                star = c == '*';
                if (c == '\n') {
                    newLine();
                }
            }
        } else {
            throw error("unexpected '/'");
        }
    }

    // ------------------------------------------------------------------ tokens

    /** The kind of the next token, without consuming it. */
    public Token peek() {
        if (peeked != null) {
            return peeked;
        }
        int c;
        switch (scopes[depth]) {
            case EMPTY_DOCUMENT -> {
                if (!started) {
                    started = true;
                    if (current() == 0xFEFF) {
                        position++;
                        lineStart = offset();
                    }
                }
                c = skipWhitespace();
                if (c < 0) {
                    if (options.multipleValues()) {
                        return peeked = Token.END_DOCUMENT;
                    }
                    throw error("the input is empty");
                }
                scopes[depth] = NONEMPTY_DOCUMENT;
            }
            case NONEMPTY_DOCUMENT -> {
                if (options.multipleValues() && offset() - documentStart > limits.maxDocumentLength()) {
                    throw limit("document is longer than " + limits.maxDocumentLength() + " characters");
                }
                c = skipWhitespace();
                if (c < 0) {
                    return peeked = Token.END_DOCUMENT;
                }
                if (!options.multipleValues()) {
                    throw error("unexpected content after the JSON value");
                }
                // Each value of a stream of documents gets its own size budget.
                documentStart = offset();
                values = 0;
            }
            case EMPTY_ARRAY -> {
                c = skipWhitespace();
                if (c == ']') {
                    position++;
                    return peeked = Token.END_ARRAY;
                }
                scopes[depth] = NONEMPTY_ARRAY;
            }
            case NONEMPTY_ARRAY -> {
                c = skipWhitespace();
                if (c == ']') {
                    position++;
                    return peeked = Token.END_ARRAY;
                }
                if (c != ',') {
                    throw error(c < 0 ? "unexpected end of input" : "expected ',' or ']'");
                }
                position++;
                c = skipWhitespace();
                if (c == ']' && syntax.allowsTrailingCommas()) {
                    position++;
                    return peeked = Token.END_ARRAY;
                }
            }
            case EMPTY_OBJECT, NONEMPTY_OBJECT -> {
                c = skipWhitespace();
                if (c == '}') {
                    position++;
                    return peeked = Token.END_OBJECT;
                }
                if (scopes[depth] == NONEMPTY_OBJECT) {
                    if (c != ',') {
                        throw error(c < 0 ? "unexpected end of input" : "expected ',' or '}'");
                    }
                    position++;
                    c = skipWhitespace();
                    if (c == '}' && syntax.allowsTrailingCommas()) {
                        position++;
                        return peeked = Token.END_OBJECT;
                    }
                }
                if (c != '"' && !(syntax == Syntax.JSON5 && (c == '\'' || c == '\\' || c >= 0 && isNameStart(c)
                        || c >= 0 && Character.isHighSurrogate((char) c)))) {
                    throw error(c < 0 ? "unexpected end of input" : "expected a member name");
                }
                return peeked = Token.NAME;
            }
            case DANGLING_NAME -> {
                c = skipWhitespace();
                if (c != ':') {
                    throw error("expected ':'");
                }
                position++;
                c = skipWhitespace();
                scopes[depth] = NONEMPTY_OBJECT;
            }
            default -> throw new IllegalStateException("corrupt reader state");
        }
        return peeked = value(c);
    }

    private Token value(int c) {
        if (c < 0) {
            throw error("unexpected end of input");
        }
        if (scopes[depth] == NONEMPTY_ARRAY) {
            indexes[depth]++;
            countEntry();
        }
        if (++values > limits.maxValues()) {
            throw limit("more than " + limits.maxValues() + " values");
        }
        if (c == '{') {
            position++;
            return Token.BEGIN_OBJECT;
        }
        if (c == '[') {
            position++;
            return Token.BEGIN_ARRAY;
        }
        if (c == '"' || c == '\'' && syntax == Syntax.JSON5) {
            return Token.STRING;
        }
        return bareWord();
    }

    private void countEntry() {
        if (++counts[depth] > limits.maxEntries()) {
            throw limit("more than " + limits.maxEntries() + " entries in one object or array");
        }
    }

    private boolean isDelimiter(int c) {
        return switch (c) {
            case ' ', '\t', '\r', '\n', ',', ':', '[', ']', '{', '}', '"', '/' -> true;
            default -> syntax == Syntax.JSON5 && isJson5Space(c);
        };
    }

    /** Numbers, {@code true}, {@code false} and {@code null}. */
    private Token bareWord() {
        int max = Math.max(limits.maxNumberLength(), "-Infinity".length());
        // Fast path: the word ends inside the buffer, within the limit.
        int start = position;
        int stop = (int) Math.min(end, (long) start + max + 1);
        int p = start;
        while (p < stop && !isDelimiter(buffer[p])) {
            p++;
        }
        String text;
        if (p < end && p - start <= max) {
            int length = p - start;
            if (length == 0) {
                throw error("unexpected character " + describe(buffer[p]));
            }
            position = p;
            if (isWord(start, length, "true") || isWord(start, length, "false")) {
                scalar = length == 4 ? "true" : "false";
                return Token.BOOLEAN;
            }
            if (isWord(start, length, "null")) {
                return Token.NULL;
            }
            text = new String(buffer, start, length);
        } else {
            text = bareWordAcrossBuffers(max);
            if (text.equals("true") || text.equals("false")) {
                scalar = text;
                return Token.BOOLEAN;
            }
            if (text.equals("null")) {
                return Token.NULL;
            }
        }
        return number(text);
    }

    private boolean isWord(int start, int length, String word) {
        if (length != word.length()) {
            return false;
        }
        for (int i = 0; i < length; i++) {
            if (buffer[start + i] != word.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    /** A word that may continue past the end of the buffer; also reports words over the limit. */
    private String bareWordAcrossBuffers(int max) {
        StringBuilder word = new StringBuilder(16);
        for (int c = current(); c >= 0 && !isDelimiter(c); c = current()) {
            if (word.length() >= max) {
                throw limit("number or literal is longer than " + max + " characters");
            }
            word.append((char) c);
            position++;
        }
        if (word.length() == 0) {
            throw error("unexpected character " + describe(current()));
        }
        return word.toString();
    }

    private Token number(String text) {
        if (!JsonNumber.isJsonNumber(text)) {
            String normalized = syntax == Syntax.JSON5 ? normalizeJson5Number(text) : null;
            if (normalized == null) {
                throw error(hint(text));
            }
            text = normalized;
        } else if (text.length() > limits.maxNumberLength()) {
            throw limit("number is longer than " + limits.maxNumberLength() + " characters");
        }
        checkExponent(text);
        scalar = text;
        return Token.NUMBER;
    }

    /** Explains a bad literal without repeating it (it may be a secret). */
    private static String hint(String text) {
        if (text.equals("NaN") || text.endsWith("Infinity")) {
            return "NaN and Infinity are not allowed in JSON";
        }
        if (text.startsWith("'")) {
            return "strings must use double quotes";
        }
        int digits = text.startsWith("-") ? 1 : 0;
        if (text.length() > digits + 1 && text.charAt(digits) == '0' && Character.isDigit(text.charAt(digits + 1))) {
            return "numbers must not have leading zeros";
        }
        return "invalid literal or number";
    }

    private void checkExponent(String text) {
        int e = Math.max(text.indexOf('e'), text.indexOf('E'));
        if (e < 0 || text.endsWith("Infinity")) {
            return;
        }
        long exponent = 0;
        for (int i = e + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= '0' && c <= '9') {
                exponent = exponent * 10 + (c - '0');
                if (exponent > limits.maxNumberExponent()) {
                    throw limit("number exponent is larger than " + limits.maxNumberExponent());
                }
            }
        }
    }

    private static String normalizeJson5Number(String text) {
        String sign = "";
        String body = text;
        if (!body.isEmpty() && (body.charAt(0) == '+' || body.charAt(0) == '-')) {
            sign = body.charAt(0) == '-' ? "-" : "";
            body = body.substring(1);
        }
        if (body.equals("Infinity")) {
            return sign + body;
        }
        if (body.equals("NaN")) {
            return body;
        }
        if (body.startsWith("0x") || body.startsWith("0X")) {
            if (body.length() == 2) {
                return null;
            }
            for (int i = 2; i < body.length(); i++) {
                if (hexDigit(body.charAt(i)) < 0) {
                    return null;
                }
            }
            return sign + new BigInteger(body.substring(2), 16);
        }
        if (body.startsWith(".")) {
            // ".5" is a number, "." and ".e1" are not.
            if (body.length() < 2 || body.charAt(1) < '0' || body.charAt(1) > '9') {
                return null;
            }
            body = "0" + body;
        }
        int dot = body.indexOf('.');
        if (dot > 0 && (dot + 1 == body.length() || body.charAt(dot + 1) == 'e' || body.charAt(dot + 1) == 'E')) {
            // "5." is valid JSON5, but a lone "." is not
            body = body.substring(0, dot) + body.substring(dot + 1);
        }
        String result = sign + body;
        return JsonNumber.isJsonNumber(result) ? result : null;
    }

    // ------------------------------------------------------------------ strings

    private static int hexDigit(int c) {
        if (c >= '0' && c <= '9') {
            return c - '0';
        }
        if (c >= 'a' && c <= 'f') {
            return c - 'a' + 10;
        }
        if (c >= 'A' && c <= 'F') {
            return c - 'A' + 10;
        }
        return -1;
    }

    private int hex(int count) {
        int result = 0;
        for (int i = 0; i < count; i++) {
            int digit = hexDigit(current());
            if (digit < 0) {
                throw error("invalid escape sequence");
            }
            position++;
            result = result * 16 + digit;
        }
        return result;
    }

    private String quotedString(int maxLength, String what) {
        char quote = buffer[position++];
        // Fast path: the whole string is in the buffer and needs no decoding.
        int start = position;
        while (position < end) {
            char c = buffer[position];
            if (c == quote) {
                int length = position - start;
                if (length > maxLength) {
                    throw limit(what + " is longer than " + maxLength + " characters");
                }
                position++;
                return new String(buffer, start, length);
            }
            if (c == '\\' || c < 0x20 || Character.isSurrogate(c)) {
                break;
            }
            position++;
        }
        StringBuilder out = new StringBuilder(Math.max(16, (position - start) * 2));
        out.append(buffer, start, position - start);
        while (true) {
            if (out.length() > maxLength) {
                throw limit(what + " is longer than " + maxLength + " characters");
            }
            if (current() < 0) {
                throw error("unterminated " + what);
            }
            int run = position;
            while (position < end) {
                char c = buffer[position];
                if (c == quote || c == '\\' || c < 0x20 || Character.isSurrogate(c)) {
                    break;
                }
                position++;
            }
            if (position > run) {
                out.append(buffer, run, position - run);
                continue;
            }
            char c = buffer[position++];
            if (c == quote) {
                return out.toString();
            }
            if (c == '\\') {
                escape(out);
            } else if (c < 0x20) {
                if (syntax != Syntax.JSON5 || c == '\n' || c == '\r') {
                    throw error("unescaped control character in " + what);
                }
                out.append(c);
            } else if (Character.isHighSurrogate(c)) {
                int low = current();
                if (low < 0 || !Character.isLowSurrogate((char) low)) {
                    throw error("unpaired surrogate in " + what);
                }
                position++;
                out.append(c).append((char) low);
            } else {
                throw error("unpaired surrogate in " + what);
            }
        }
    }

    private void escape(StringBuilder out) {
        int c = current();
        if (c < 0) {
            throw error("unterminated escape sequence");
        }
        position++;
        switch (c) {
            case '"', '\\', '/' -> out.append((char) c);
            case 'b' -> out.append('\b');
            case 'f' -> out.append('\f');
            case 'n' -> out.append('\n');
            case 'r' -> out.append('\r');
            case 't' -> out.append('\t');
            case 'u' -> unicodeEscape(out);
            default -> {
                if (syntax != Syntax.JSON5) {
                    throw error("invalid escape sequence");
                }
                json5Escape(out, (char) c);
            }
        }
    }

    private void unicodeEscape(StringBuilder out) {
        char unit = (char) hex(4);
        if (Character.isLowSurrogate(unit)) {
            throw error("unpaired surrogate escape");
        }
        out.append(unit);
        if (Character.isHighSurrogate(unit)) {
            if (current() != '\\') {
                throw error("unpaired surrogate escape");
            }
            position++;
            if (current() != 'u') {
                throw error("unpaired surrogate escape");
            }
            position++;
            char low = (char) hex(4);
            if (!Character.isLowSurrogate(low)) {
                throw error("unpaired surrogate escape");
            }
            out.append(low);
        }
    }

    private void json5Escape(StringBuilder out, char c) {
        switch (c) {
            case 'v' -> out.append((char) 0x0B);
            case 'x' -> out.append((char) hex(2));
            case '0' -> {
                int next = current();
                if (next >= '0' && next <= '9') {
                    throw error("invalid escape sequence");
                }
                out.append((char) 0);
            }
            case '\n' -> newLine();
            case '\r' -> {
                if (current() == '\n') {
                    position++;
                    newLine();
                }
            }
            case 0x2028, 0x2029 -> newLine();
            default -> {
                if (c >= '1' && c <= '9' || Character.isSurrogate(c)) {
                    throw error("invalid escape sequence");
                }
                out.append(c);
            }
        }
    }

    private static boolean isNameStart(int c) {
        return c == '$' || c == '_' || Character.isLetter(c) || Character.getType(c) == Character.LETTER_NUMBER;
    }

    private static boolean isNamePart(int c) {
        if (isNameStart(c) || Character.isDigit(c) || c == 0x200C || c == 0x200D) {
            return true;
        }
        int type = Character.getType(c);
        return type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK
                || type == Character.CONNECTOR_PUNCTUATION;
    }

    /** An unquoted JSON5 member name. */
    private String identifier() {
        StringBuilder out = new StringBuilder();
        while (true) {
            int c = current();
            if (c < 0) {
                break;
            }
            boolean escaped = false;
            if (c == '\\') {
                position++;
                if (current() != 'u') {
                    throw error("invalid escape in member name");
                }
                position++;
                c = hex(4);
                escaped = true;
            }
            if (Character.isHighSurrogate((char) c)) {
                if (!escaped) {
                    position++;
                }
                int low = current();
                if (low < 0 || !Character.isLowSurrogate((char) low)) {
                    throw error("unpaired surrogate in member name");
                }
                int codePoint = Character.toCodePoint((char) c, (char) low);
                if (!(out.length() == 0 ? isNameStart(codePoint) : isNamePart(codePoint))) {
                    throw error("invalid character in member name");
                }
                position++;
                out.appendCodePoint(codePoint);
            } else if (out.length() == 0 ? isNameStart(c) : isNamePart(c)) {
                if (!escaped) {
                    position++;
                }
                out.append((char) c);
            } else if (escaped) {
                throw error("invalid escape in member name");
            } else {
                break;
            }
            if (out.length() > limits.maxNameLength()) {
                throw limit("member name is longer than " + limits.maxNameLength() + " characters");
            }
        }
        if (out.length() == 0) {
            throw error("expected a member name");
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ consuming

    private void expect(Token wanted) {
        Token actual = peek();
        if (actual != wanted) {
            throw error("expected " + wanted + " but found " + actual);
        }
        peeked = null;
    }

    public void beginObject() {
        expect(Token.BEGIN_OBJECT);
        push(EMPTY_OBJECT);
    }

    public void beginArray() {
        expect(Token.BEGIN_ARRAY);
        push(EMPTY_ARRAY);
    }

    public void endObject() {
        expect(Token.END_OBJECT);
        pop();
    }

    public void endArray() {
        expect(Token.END_ARRAY);
        pop();
    }

    private void push(int scope) {
        if (depth >= limits.maxDepth()) {
            throw limit("nesting is deeper than " + limits.maxDepth());
        }
        depth++;
        if (depth == scopes.length) {
            int size = scopes.length * 2;
            scopes = Arrays.copyOf(scopes, size);
            names = Arrays.copyOf(names, size);
            indexes = Arrays.copyOf(indexes, size);
            counts = Arrays.copyOf(counts, size);
            seenNames = Arrays.copyOf(seenNames, size);
        }
        scopes[depth] = scope;
        names[depth] = null;
        indexes[depth] = -1;
        counts[depth] = 0;
        seenNames[depth] = null;
    }

    private void pop() {
        seenNames[depth] = null;
        names[depth] = null;
        depth--;
    }

    /** Whether the current object or array has another member or element. */
    public boolean hasNext() {
        Token token = peek();
        return token != Token.END_OBJECT && token != Token.END_ARRAY && token != Token.END_DOCUMENT;
    }

    public String nextName() {
        String name = readName();
        if (options.duplicateKeys() == DuplicateKeys.REJECT) {
            if (seenNames[depth] == null) {
                seenNames[depth] = new HashSet<>();
            }
            // String is Comparable, so HashSet stays O(log n) even against crafted collisions.
            if (!seenNames[depth].add(name)) {
                throw error("duplicate member name");
            }
        }
        return name;
    }

    /** A member name without the duplicate check, for {@link #readValue}, which checks in the tree. */
    private String readName() {
        expect(Token.NAME);
        countEntry();
        int c = current();
        String name = c == '"' || c == '\'' ? quotedString(limits.maxNameLength(), "member name") : identifier();
        names[depth] = name;
        scopes[depth] = DANGLING_NAME;
        return name;
    }

    public String nextString() {
        expect(Token.STRING);
        return quotedString(limits.maxStringLength(), "string");
    }

    public JsonNumber nextNumber() {
        expect(Token.NUMBER);
        return JsonNumber.parse(scalar);
    }

    public boolean nextBoolean() {
        expect(Token.BOOLEAN);
        return scalar.equals("true");
    }

    public void nextNull() {
        expect(Token.NULL);
    }

    public int nextInt() {
        JsonNumber number = nextNumber();
        try {
            return number.intValue();
        } catch (JsonException e) {
            throw error(e.getMessage());
        }
    }

    public long nextLong() {
        JsonNumber number = nextNumber();
        try {
            return number.longValue();
        } catch (JsonException e) {
            throw error(e.getMessage());
        }
    }

    public double nextDouble() {
        JsonNumber number = nextNumber();
        try {
            return number.doubleValue();
        } catch (JsonException e) {
            throw error(e.getMessage());
        }
    }

    /** Skips the next value, still validating it. A pending member name is skipped with its value. */
    public void skipValue() {
        if (peek() == Token.NAME) {
            nextName();
        }
        int open = 0;
        do {
            switch (peek()) {
                case BEGIN_OBJECT -> {
                    beginObject();
                    open++;
                }
                case BEGIN_ARRAY -> {
                    beginArray();
                    open++;
                }
                case END_OBJECT -> {
                    endObject();
                    open--;
                }
                case END_ARRAY -> {
                    endArray();
                    open--;
                }
                case NAME -> nextName();
                case STRING -> nextString();
                case NUMBER, BOOLEAN, NULL -> peeked = null;
                case END_DOCUMENT -> throw error("unexpected end of input");
            }
        } while (open > 0);
    }

    /** Reads the next value as a tree. */
    public JsonValue readValue() {
        ArrayDeque<JsonValue> open = new ArrayDeque<>();
        String name = null;
        while (true) {
            JsonValue value;
            boolean container = false;
            switch (peek()) {
                case NAME -> {
                    if (open.isEmpty()) {
                        throw error("expected a value but found a member name");
                    }
                    name = readName();
                    if (((JsonObject) open.peek()).has(name)) {
                        if (options.duplicateKeys() == DuplicateKeys.REJECT) {
                            throw error("duplicate member name");
                        }
                        if (options.duplicateKeys() == DuplicateKeys.FIRST_WINS) {
                            skipValue();
                        }
                    }
                    continue;
                }
                case BEGIN_OBJECT -> {
                    beginObject();
                    value = new JsonObject();
                    container = true;
                }
                case BEGIN_ARRAY -> {
                    beginArray();
                    value = new JsonArray();
                    container = true;
                }
                case END_OBJECT, END_ARRAY -> {
                    if (open.isEmpty()) {
                        throw error("expected a value");
                    }
                    if (peeked == Token.END_OBJECT) {
                        endObject();
                    } else {
                        endArray();
                    }
                    JsonValue finished = open.pop();
                    if (open.isEmpty()) {
                        return finished;
                    }
                    continue;
                }
                case STRING -> value = new JsonString(nextString());
                case NUMBER -> value = nextNumber();
                case BOOLEAN -> value = JsonBool.of(nextBoolean());
                case NULL -> {
                    nextNull();
                    value = JsonNull.INSTANCE;
                }
                default -> throw error("unexpected end of input");
            }
            JsonValue parent = open.peek();
            if (parent instanceof JsonObject object) {
                object.put(name, value);
            } else if (parent instanceof JsonArray array) {
                array.add(value);
            }
            if (container) {
                open.push(value);
            } else if (parent == null) {
                return value;
            }
        }
    }

    /** Verifies that nothing but whitespace follows. */
    public void expectEnd() {
        if (peek() != Token.END_DOCUMENT) {
            throw error("unexpected content after the JSON value");
        }
    }

    // ------------------------------------------------------------------ errors

    /** Where the reader is, such as {@code $.users[2].name}. Safe to log. */
    public String path() {
        StringBuilder out = new StringBuilder("$");
        for (int i = 1; i <= depth; i++) {
            if (scopes[i] == EMPTY_ARRAY || scopes[i] == NONEMPTY_ARRAY) {
                if (indexes[i] >= 0) {
                    out.append('[').append(indexes[i]).append(']');
                }
            } else if (names[i] != null) {
                appendName(out, names[i]);
            }
        }
        return out.length() <= 200 ? out.toString() : "$…" + out.substring(out.length() - 200);
    }

    /** Names come from the input: shorten them and strip anything that could forge a log line. */
    private static void appendName(StringBuilder out, String name) {
        boolean plain = !name.isEmpty() && name.length() <= 40
                && name.chars().allMatch(c -> c < 128 && (Character.isLetterOrDigit(c) || c == '_'));
        if (plain) {
            out.append('.').append(name);
            return;
        }
        out.append("['");
        for (int i = 0; i < Math.min(name.length(), 40); i++) {
            char c = name.charAt(i);
            out.append(c >= 0x20 && c < 0x7F && c != '\'' && c != '\\' ? c : '?');
        }
        out.append(name.length() > 40 ? "…']" : "']");
    }

    private static String describe(int c) {
        if (c < 0) {
            return "(end of input)";
        }
        return c > 0x20 && c < 0x7F ? "'" + (char) c + "'" : String.format("U+%04X", c);
    }

    private JsonParseException error(String message) {
        return new JsonParseException(message, null, path(), line, column());
    }

    private JsonLimitException limit(String message) {
        return new JsonLimitException(message, path(), line, column());
    }

    @Override
    public void close() {
        try {
            in.close();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
