package io.github.b077as.json.query;

import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonValue;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** RFC 6901 JSON Pointer, such as {@code /users/0/name}. */
public final class JsonPointer {

    private final List<String> tokens;

    private JsonPointer(List<String> tokens) {
        this.tokens = tokens;
    }

    public static JsonPointer parse(String pointer) {
        Objects.requireNonNull(pointer, "pointer");
        List<String> tokens = new ArrayList<>();
        if (!pointer.isEmpty()) {
            if (pointer.charAt(0) != '/') {
                throw new JsonException("a JSON Pointer is empty or starts with '/'");
            }
            for (String raw : pointer.substring(1).split("/", -1)) {
                tokens.add(unescape(raw));
            }
        }
        return new JsonPointer(tokens);
    }

    private static String unescape(String token) {
        if (token.indexOf('~') < 0) {
            return token;
        }
        StringBuilder out = new StringBuilder(token.length());
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '~') {
                char next = i + 1 < token.length() ? token.charAt(i + 1) : ' ';
                if (next != '0' && next != '1') {
                    throw new JsonException("invalid escape in JSON Pointer");
                }
                out.append(next == '0' ? '~' : '/');
                i++;
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Escapes one member name for use inside a pointer. */
    public static String escape(String token) {
        return token.replace("~", "~0").replace("/", "~1");
    }

    public List<String> tokens() {
        return List.copyOf(tokens);
    }

    /** Whether this pointer leads to an ancestor of (not the same place as) {@code other}. */
    boolean isProperPrefixOf(JsonPointer other) {
        return tokens.size() < other.tokens.size() && other.tokens.subList(0, tokens.size()).equals(tokens);
    }

    /** An array index without sign or leading zeros, or -1. */
    static int index(String token) {
        int length = token.length();
        if (length == 0 || length > 9 || length > 1 && token.charAt(0) == '0') {
            return -1;
        }
        for (int i = 0; i < length; i++) {
            if (token.charAt(i) < '0' || token.charAt(i) > '9') {
                return -1;
            }
        }
        return Integer.parseInt(token);
    }

    private static JsonValue step(JsonValue node, String token) {
        if (node instanceof JsonObject object) {
            return object.opt(token).orElse(null);
        }
        if (node instanceof JsonArray array) {
            int index = index(token);
            return index >= 0 && index < array.size() ? array.get(index) : null;
        }
        return null;
    }

    public Optional<JsonValue> find(JsonValue root) {
        JsonValue node = root;
        for (int i = 0; i < tokens.size() && node != null; i++) {
            node = step(node, tokens.get(i));
        }
        return Optional.ofNullable(node);
    }

    private JsonValue parent(JsonValue root) {
        JsonValue node = root;
        for (int i = 0; i < tokens.size() - 1; i++) {
            node = step(node, tokens.get(i));
            if (node == null) {
                throw new JsonException("the pointer's parent does not exist");
            }
        }
        return node;
    }

    private String last() {
        if (tokens.isEmpty()) {
            throw new JsonException("the whole document cannot be changed in place");
        }
        return tokens.get(tokens.size() - 1);
    }

    /** Adds or replaces an object member, or inserts into an array ({@code -} appends). */
    void add(JsonValue root, JsonValue value) {
        String token = last();
        JsonValue parent = parent(root);
        if (parent instanceof JsonObject object) {
            object.put(token, value);
        } else if (parent instanceof JsonArray array) {
            int index = token.equals("-") ? array.size() : index(token);
            if (index < 0 || index > array.size()) {
                throw new JsonException("invalid array index in pointer");
            }
            array.insert(index, value);
        } else {
            throw new JsonException("the pointer's parent is not a container");
        }
    }

    /** Sets an existing or new member, or replaces an array element. Changes {@code root}. */
    public void set(JsonValue root, JsonValue value) {
        String token = last();
        JsonValue parent = parent(root);
        if (parent instanceof JsonArray array && !token.equals("-") && index(token) < array.size()
                && index(token) >= 0) {
            array.set(index(token), value);
        } else {
            add(root, value);
        }
    }

    /** Removes and returns the value, which must exist. Changes {@code root}. */
    public JsonValue remove(JsonValue root) {
        String token = last();
        JsonValue parent = parent(root);
        if (parent instanceof JsonObject object && object.has(token)) {
            return object.remove(token);
        }
        if (parent instanceof JsonArray array && index(token) >= 0 && index(token) < array.size()) {
            return array.remove(index(token));
        }
        throw new JsonException("nothing to remove at the pointer");
    }

    @Override
    public String toString() {
        StringBuilder out = new StringBuilder();
        for (String token : tokens) {
            out.append('/').append(escape(token));
        }
        return out.toString();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof JsonPointer pointer && tokens.equals(pointer.tokens);
    }

    @Override
    public int hashCode() {
        return tokens.hashCode();
    }
}
