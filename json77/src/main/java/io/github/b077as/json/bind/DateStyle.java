package io.github.b077as.json.bind;

/** How points in time are written. Dates and times without a zone are always ISO-8601 text. */
public enum DateStyle {
    /** Whatever the mapper is configured with (ISO unless changed). */
    DEFAULT,
    /** ISO-8601 text, such as {@code 2026-12-12T10:15:30Z}. */
    ISO,
    /** Seconds since 1970, with a fraction if needed. */
    EPOCH_SECONDS,
    /** Whole milliseconds since 1970. */
    EPOCH_MILLIS
}
