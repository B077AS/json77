package io.github.b077as.json.bind;

/** Which properties of an object are written. */
public enum Inclusion {
    ALWAYS,
    /** Skip null and empty Optional. */
    NON_NULL,
    /** Also skip empty strings, arrays, collections and maps. */
    NON_EMPTY
}
