package io.github.b077as.json.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The closed list of subtypes of a type that is not {@code sealed}. A {@code sealed} type needs no
 * annotation at all. json77 never turns a class name found in the input into a class.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface JsonSubTypes {

    Type[] value();

    @interface Type {
        Class<?> value();

        /** Name used in JSON; empty means {@link JsonTypeName} or the simple class name. */
        String name() default "";
    }
}
