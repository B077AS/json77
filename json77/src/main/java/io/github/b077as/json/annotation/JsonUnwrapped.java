package io.github.b077as.json.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Writes the members of a nested object into the enclosing one, and reads them back from there.
 *
 * <pre>{@code
 * record Address(String street, String city) {}
 * record User(String name, @JsonUnwrapped(prefix = "home_") Address home) {}
 * // {"name":"Ann","home_street":"Main St","home_city":"Rome"}
 * }</pre>
 *
 * The nested type must be a plain class or record: not polymorphic, not a collection, no
 * {@link JsonExtras}. Names that would clash with the enclosing class are an error when json77
 * first meets the class. A {@code null} value writes nothing; on input, the nested object is
 * {@code null} when none of its members are present.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
public @interface JsonUnwrapped {
    /** Put before every nested member name. */
    String prefix() default "";
    /** Put after every nested member name. */
    String suffix() default "";
}
