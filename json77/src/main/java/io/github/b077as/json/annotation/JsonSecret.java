package io.github.b077as.json.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Reads normally, but writes {@code "******"} instead of the value. {@link
 * io.github.b077as.json.tools.Redactor#forType} masks the same members in logged JSON.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
public @interface JsonSecret {
    /**
     * Show this many characters at the end, such as {@code "******1234"} for a card number. Only a
     * string or number at least twice as long shows them; anything shorter is masked entirely.
     */
    int keepLast() default 0;
}
