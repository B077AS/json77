package io.github.b077as.json;

/** The input is not acceptable JSON (bad syntax, bad encoding, duplicate key, ...). */
public class JsonParseException extends JsonException {

    public JsonParseException(String message) {
        super(message);
    }

    public JsonParseException(String message, Throwable cause, String path, int line, int column) {
        super(message, cause, path, line, column);
    }
}
