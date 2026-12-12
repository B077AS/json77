package io.github.b077as.json;

import java.util.Objects;

/**
 * How input is read.
 *
 * @param multipleValues accept several whitespace-separated top-level values (NDJSON, JSON Lines)
 */
public record ReadOptions(Syntax syntax, DuplicateKeys duplicateKeys, Limits limits, boolean multipleValues) {

    private static final ReadOptions DEFAULTS =
            new ReadOptions(Syntax.STRICT, DuplicateKeys.REJECT, Limits.defaults(), false);

    public ReadOptions {
        Objects.requireNonNull(syntax, "syntax");
        Objects.requireNonNull(duplicateKeys, "duplicateKeys");
        Objects.requireNonNull(limits, "limits");
    }

    public static ReadOptions defaults() {
        return DEFAULTS;
    }

    public ReadOptions withSyntax(Syntax value) {
        return new ReadOptions(value, duplicateKeys, limits, multipleValues);
    }

    public ReadOptions withDuplicateKeys(DuplicateKeys value) {
        return new ReadOptions(syntax, value, limits, multipleValues);
    }

    public ReadOptions withLimits(Limits value) {
        return new ReadOptions(syntax, duplicateKeys, value, multipleValues);
    }

    public ReadOptions withMultipleValues(boolean value) {
        return new ReadOptions(syntax, duplicateKeys, limits, value);
    }
}
