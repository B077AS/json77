package io.github.b077as.json;

/** A configured {@link Limits resource limit} was exceeded. */
public class JsonLimitException extends JsonParseException {

    public JsonLimitException(String message) {
        super(message);
    }

    public JsonLimitException(String message, String path, int line, int column) {
        super(message, null, path, line, column);
    }
}
