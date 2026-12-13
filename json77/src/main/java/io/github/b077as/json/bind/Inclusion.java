package io.github.b077as.json.bind;

/** Which properties of an object are written. */
public enum Inclusion {
    ALWAYS,
    /** Skip null and empty Optional. */
    NON_NULL,
    /** Also skip empty strings, arrays, collections and maps. */
    NON_EMPTY,
    /**
     * Skip what reading would give back anyway: a value equal to the property's {@link
     * io.github.b077as.json.annotation.JsonDefault}; without one, what {@link #NON_EMPTY} skips,
     * and {@code 0} or {@code false} in a primitive property.
     */
    NON_DEFAULT
}
