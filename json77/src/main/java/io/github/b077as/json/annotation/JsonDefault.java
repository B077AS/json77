package io.github.b077as.json.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The value a property takes when the input leaves it out, written as JSON text. Records and
 * constructors cannot have field initializers; this gives them defaults.
 *
 * <pre>{@code
 * record Settings(@JsonDefault("20") int pageSize,
 *                 @JsonDefault("\"en\"") String locale,
 *                 @JsonDefault("[]") List<String> tags) {}
 * }</pre>
 *
 * The text is parsed and bound once, when json77 first meets the class, so a default that is not
 * valid JSON or does not fit the property fails straight away. Every read binds it again: each
 * object gets its own copy, never a shared list.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
public @interface JsonDefault {
    /** The default as JSON, such as {@code 20}, {@code "\"en\""}, {@code []} or {@code {"x":1}}. */
    String value();
    /** Also use the default when the input has {@code null} for this property. */
    boolean onNull() default false;
}
