package io.github.b077as.json;

/**
 * Resource limits, enforced while reading. They exist so that a hostile document cannot exhaust
 * memory, CPU or the call stack. There is exactly one parser in json77, so there is exactly one place
 * where these are enforced.
 *
 * @param maxDepth          nesting of objects and arrays (at most {@value #HARD_MAX_DEPTH})
 * @param maxDocumentLength characters in one input
 * @param maxStringLength   characters in one string value
 * @param maxNameLength     characters in one object member name
 * @param maxNumberLength   characters in one number
 * @param maxNumberExponent magnitude of an exponent, which stops {@code 1e999999999} from becoming a
 *                          gigabyte-sized {@code BigInteger}
 * @param maxEntries        members of one object, or elements of one array
 * @param maxValues         values in the whole document
 */
public record Limits(int maxDepth, long maxDocumentLength, int maxStringLength, int maxNameLength,
                     int maxNumberLength, int maxNumberExponent, int maxEntries, long maxValues) {

    /** Upper bound for {@link #maxDepth}: deeper trees risk a stack overflow in recursive code. */
    public static final int HARD_MAX_DEPTH = 2000;

    private static final Limits DEFAULTS =
            new Limits(256, 16_000_000L, 8_000_000, 16_384, 1000, 10_000, 1_000_000, 2_000_000L);
    private static final Limits STRICT =
            new Limits(32, 1_000_000L, 100_000, 256, 100, 1000, 10_000, 100_000L);
    private static final Limits LARGE =
            new Limits(1000, 1_000_000_000L, 100_000_000, 65_536, 10_000, 100_000, 50_000_000, 100_000_000L);

    public Limits {
        if (maxDepth < 1 || maxDepth > HARD_MAX_DEPTH) {
            throw new IllegalArgumentException("maxDepth must be between 1 and " + HARD_MAX_DEPTH);
        }
        if (maxDocumentLength < 1 || maxStringLength < 0 || maxNameLength < 0 || maxNumberLength < 1
                || maxNumberExponent < 0 || maxEntries < 0 || maxValues < 1) {
            throw new IllegalArgumentException("limits must be positive");
        }
    }

    /** Sensible limits for general use. */
    public static Limits defaults() {
        return DEFAULTS;
    }

    /** Tight limits for endpoints exposed to anonymous clients. */
    public static Limits strict() {
        return STRICT;
    }

    /** Generous limits for trusted bulk data only. */
    public static Limits large() {
        return LARGE;
    }

    public Limits withMaxDepth(int value) {
        return new Limits(value, maxDocumentLength, maxStringLength, maxNameLength, maxNumberLength,
                maxNumberExponent, maxEntries, maxValues);
    }

    public Limits withMaxDocumentLength(long value) {
        return new Limits(maxDepth, value, maxStringLength, maxNameLength, maxNumberLength,
                maxNumberExponent, maxEntries, maxValues);
    }

    public Limits withMaxStringLength(int value) {
        return new Limits(maxDepth, maxDocumentLength, value, maxNameLength, maxNumberLength,
                maxNumberExponent, maxEntries, maxValues);
    }

    public Limits withMaxNameLength(int value) {
        return new Limits(maxDepth, maxDocumentLength, maxStringLength, value, maxNumberLength,
                maxNumberExponent, maxEntries, maxValues);
    }

    public Limits withMaxNumberLength(int value) {
        return new Limits(maxDepth, maxDocumentLength, maxStringLength, maxNameLength, value,
                maxNumberExponent, maxEntries, maxValues);
    }

    public Limits withMaxNumberExponent(int value) {
        return new Limits(maxDepth, maxDocumentLength, maxStringLength, maxNameLength, maxNumberLength,
                value, maxEntries, maxValues);
    }

    public Limits withMaxEntries(int value) {
        return new Limits(maxDepth, maxDocumentLength, maxStringLength, maxNameLength, maxNumberLength,
                maxNumberExponent, value, maxValues);
    }

    public Limits withMaxValues(long value) {
        return new Limits(maxDepth, maxDocumentLength, maxStringLength, maxNameLength, maxNumberLength,
                maxNumberExponent, maxEntries, value);
    }
}
