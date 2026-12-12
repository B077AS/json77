package io.github.b077as.json;

/** Which dialect of JSON is accepted on input. Output is always standard JSON. */
public enum Syntax {
    /** RFC 8259, nothing more. The default. */
    STRICT,
    /** JSON with comments and trailing commas, as used by many configuration files. */
    JSONC,
    /** The full <a href="https://spec.json5.org/">JSON5</a> grammar. */
    JSON5;

    public boolean allowsComments() {
        return this != STRICT;
    }

    public boolean allowsTrailingCommas() {
        return this != STRICT;
    }
}
