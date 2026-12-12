package io.github.b077as.json.annotation;

import io.github.b077as.json.bind.DateStyle;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Per-property formatting of dates and numbers. Also applies to the elements of a collection. */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
public @interface JsonFormat {

    /** A {@link java.time.format.DateTimeFormatter} pattern, such as {@code dd/MM/uuuu}. */
    String pattern() default "";

    /** Time zone for patterns that need one, such as {@code Europe/Rome}. */
    String zone() default "";

    DateStyle date() default DateStyle.DEFAULT;

    /** Write a number as a string (64-bit ids lose precision in JavaScript) and accept it back. */
    boolean asString() default false;
}
