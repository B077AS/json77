package io.github.b077as.json.stream;

import io.github.b077as.json.JsonLimitException;
import io.github.b077as.json.JsonParseException;
import io.github.b077as.json.Limits;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Cuts a chunked (asynchronous, non-blocking) input into complete JSON texts.
 *
 * <p>It only tracks where a value ends; it does not validate. Every text it returns must be parsed
 * by {@link JsonReader}, which is how asynchronous input gets exactly the same grammar and limits as
 * blocking input. Strict JSON only.
 *
 * <pre>{@code
 * JsonFramer framer = JsonFramer.arrayElements(Limits.defaults());
 * for (CharSequence chunk : chunks) {
 *     for (String element : framer.feed(chunk)) { handle(Json.parse(element)); }
 * }
 * framer.finish().forEach(element -> handle(Json.parse(element)));
 * }</pre>
 */
public final class JsonFramer {

    private enum State { BEFORE_ARRAY, FIRST_ELEMENT, NEXT_ELEMENT, AFTER_ELEMENT, AFTER_ARRAY }

    private final Limits limits;
    /** Null until the first character decides, for {@link #auto}. */
    private Boolean array;
    private final StringBuilder value = new StringBuilder();
    private State state = State.BEFORE_ARRAY;
    private int depth;
    private boolean inString;
    private boolean escaped;
    private boolean inScalar;

    private JsonFramer(Limits limits, Boolean array) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.array = array;
    }

    /** For NDJSON, JSON Lines or concatenated JSON: one result per top-level value. */
    public static JsonFramer values(Limits limits) {
        return new JsonFramer(limits, false);
    }

    /** For a single large top-level array: one result per element. */
    public static JsonFramer arrayElements(Limits limits) {
        return new JsonFramer(limits, true);
    }

    /** Elements if the input is one array, otherwise its top-level values. */
    public static JsonFramer auto(Limits limits) {
        return new JsonFramer(limits, null);
    }

    public List<String> feed(CharSequence chunk) {
        List<String> complete = new ArrayList<>();
        for (int i = 0; i < chunk.length(); i++) {
            accept(chunk.charAt(i), complete);
        }
        return complete;
    }

    /** Signals the end of input and returns a trailing value, if any. */
    public List<String> finish() {
        List<String> complete = new ArrayList<>();
        if (Boolean.TRUE.equals(array)) {
            if (state != State.AFTER_ARRAY) {
                throw new JsonParseException("input ended inside the array");
            }
        } else if (inScalar) {
            emit(complete);
        } else if (value.length() > 0) {
            throw new JsonParseException("input ended inside a JSON value");
        }
        return complete;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n';
    }

    private void accept(char c, List<String> complete) {
        if (inString) {
            append(c);
            if (escaped) {
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '"') {
                inString = false;
                if (depth == 0) {
                    emit(complete);
                }
            }
            return;
        }
        if (inScalar) {
            if (!isSpace(c) && c != ',' && c != '[' && c != ']' && c != '{' && c != '}' && c != '"') {
                append(c);
                return;
            }
            emit(complete);
            // fall through: c still has to be handled
        }
        if (depth == 0) {
            if (isSpace(c)) {
                return;
            }
            if (array == null) {
                array = c == '[';
            }
            if (array && !acceptPunctuation(c)) {
                return;
            }
        }
        append(c);
        switch (c) {
            case '"' -> inString = true;
            case '{', '[' -> {
                if (++depth > limits.maxDepth()) {
                    throw new JsonLimitException("nesting is deeper than " + limits.maxDepth());
                }
            }
            case '}', ']' -> {
                if (--depth < 0) {
                    throw new JsonParseException("unbalanced brackets");
                }
                if (depth == 0) {
                    emit(complete);
                }
            }
            default -> {
                if (depth == 0) {
                    inScalar = true;
                }
            }
        }
    }

    /**
     * Handles the brackets and commas of the outer array.
     *
     * @return true if {@code c} starts an element
     */
    private boolean acceptPunctuation(char c) {
        switch (state) {
            case BEFORE_ARRAY -> {
                if (c != '[') {
                    throw new JsonParseException("expected a JSON array");
                }
                state = State.FIRST_ELEMENT;
                return false;
            }
            case AFTER_ELEMENT -> {
                if (c == ',') {
                    state = State.NEXT_ELEMENT;
                } else if (c == ']') {
                    state = State.AFTER_ARRAY;
                } else {
                    throw new JsonParseException("expected ',' or ']'");
                }
                return false;
            }
            case AFTER_ARRAY -> throw new JsonParseException("unexpected content after the array");
            default -> {
                if (c == ']' && state == State.FIRST_ELEMENT) {
                    state = State.AFTER_ARRAY;
                    return false;
                }
                if (c == ',' || c == ']' || c == '}') {
                    throw new JsonParseException("expected an element");
                }
                return true;
            }
        }
    }

    private void append(char c) {
        if (value.length() >= limits.maxDocumentLength()) {
            throw new JsonLimitException("value is longer than " + limits.maxDocumentLength() + " characters");
        }
        value.append(c);
    }

    private void emit(List<String> complete) {
        complete.add(value.toString());
        value.setLength(0);
        inScalar = false;
        if (Boolean.TRUE.equals(array)) {
            state = State.AFTER_ELEMENT;
        }
    }
}
