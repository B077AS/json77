package io.github.b077as.json.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The order in which properties are written. The ones named come first, in this order; the rest
 * follow in declaration order. Names are JSON or Java names of properties of the class.
 *
 * <pre>{@code
 * @JsonOrder({"id", "name"})
 * record User(String name, String email, long id) {}   // {"id":..,"name":..,"email":..}
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface JsonOrder {
    String[] value();
}
