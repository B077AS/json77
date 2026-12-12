package io.github.b077as.json;

/**
 * Base class of every error json77 raises.
 *
 * <p>Messages carry the position and the path of the problem but never the offending value, so they
 * are safe to log: no passwords or tokens end up in log files.
 */
public class JsonException extends RuntimeException {

    private final String path;
    private final int line;
    private final int column;

    public JsonException(String message) {
        this(message, null, null, 0, 0);
    }

    public JsonException(String message, Throwable cause) {
        this(message, cause, null, 0, 0);
    }

    public JsonException(String message, Throwable cause, String path, int line, int column) {
        super(describe(message, path, line, column), cause);
        this.path = path;
        this.line = line;
        this.column = column;
    }

    private static String describe(String message, String path, int line, int column) {
        StringBuilder out = new StringBuilder(message);
        if (path != null) {
            out.append(" at ").append(path);
        }
        if (line > 0) {
            out.append(" (line ").append(line).append(", column ").append(column).append(')');
        }
        return out.toString();
    }

    /** JSONPath-like location such as {@code $.users[2].name}, or {@code null} if unknown. */
    public String path() {
        return path;
    }

    /** One-based line, or 0 if unknown. */
    public int line() {
        return line;
    }

    /** One-based column, or 0 if unknown. */
    public int column() {
        return column;
    }
}
