package io.github.b077as.json;

import java.util.Objects;

/**
 * How output is formatted.
 *
 * @param indent         one level of indentation, or {@code ""} for compact output
 * @param newline        line terminator used when indenting
 * @param htmlSafe       escape every {@code < > & '}
 * @param asciiOnly      escape everything outside printable ASCII
 * @param sortKeys       write object members in sorted order
 * @param inlineWidth    when indenting a tree, keep an object or array on one line if it fits in
 *                       this many characters (0 disables)
 * @param allowNonFinite write {@code NaN} and {@code Infinity}, which is not standard JSON
 * @param scriptSafe     on by default: escape {@code </} and {@code <!} as described for htmlSafe.
 *                       Turn off only for output that is never embedded in HTML
 */
public record WriteOptions(String indent, String newline, boolean htmlSafe, boolean asciiOnly,
                           boolean sortKeys, int inlineWidth, boolean allowNonFinite, boolean scriptSafe) {

    private static final WriteOptions COMPACT = new WriteOptions("", "\n", false, false, false, 0, false, true);

    public WriteOptions {
        Objects.requireNonNull(indent, "indent");
        Objects.requireNonNull(newline, "newline");
        if (!indent.chars().allMatch(c -> c == ' ' || c == '\t')) {
            throw new IllegalArgumentException("indent may contain only spaces and tabs");
        }
        if (!newline.equals("\n") && !newline.equals("\r\n")) {
            throw new IllegalArgumentException("newline must be \\n or \\r\\n");
        }
    }

    public static WriteOptions compact() {
        return COMPACT;
    }

    /** Two-space indentation. */
    public static WriteOptions pretty() {
        return COMPACT.withIndent("  ");
    }

    /** Pretty, but short arrays and objects stay on one line. */
    public static WriteOptions smart() {
        return pretty().withInlineWidth(80);
    }

    public boolean isPretty() {
        return !indent.isEmpty();
    }

    public WriteOptions withIndent(String value) {
        return new WriteOptions(value, newline, htmlSafe, asciiOnly, sortKeys, inlineWidth, allowNonFinite, scriptSafe);
    }

    public WriteOptions withNewline(String value) {
        return new WriteOptions(indent, value, htmlSafe, asciiOnly, sortKeys, inlineWidth, allowNonFinite, scriptSafe);
    }

    public WriteOptions withHtmlSafe(boolean value) {
        return new WriteOptions(indent, newline, value, asciiOnly, sortKeys, inlineWidth, allowNonFinite, scriptSafe);
    }

    public WriteOptions withAsciiOnly(boolean value) {
        return new WriteOptions(indent, newline, htmlSafe, value, sortKeys, inlineWidth, allowNonFinite, scriptSafe);
    }

    public WriteOptions withSortKeys(boolean value) {
        return new WriteOptions(indent, newline, htmlSafe, asciiOnly, value, inlineWidth, allowNonFinite, scriptSafe);
    }

    public WriteOptions withInlineWidth(int value) {
        return new WriteOptions(indent, newline, htmlSafe, asciiOnly, sortKeys, value, allowNonFinite, scriptSafe);
    }

    public WriteOptions withAllowNonFinite(boolean value) {
        return new WriteOptions(indent, newline, htmlSafe, asciiOnly, sortKeys, inlineWidth, value, scriptSafe);
    }

    public WriteOptions withScriptSafe(boolean value) {
        return new WriteOptions(indent, newline, htmlSafe, asciiOnly, sortKeys, inlineWidth, allowNonFinite, value);
    }
}
