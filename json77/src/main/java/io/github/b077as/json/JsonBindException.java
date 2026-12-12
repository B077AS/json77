package io.github.b077as.json;

/** Valid JSON that cannot be mapped to the requested Java type, or a Java object that cannot be written. */
public class JsonBindException extends JsonException {

    public JsonBindException(String message) {
        super(message);
    }

    public JsonBindException(String message, Throwable cause, String path) {
        super(message, cause, path, 0, 0);
    }
}
