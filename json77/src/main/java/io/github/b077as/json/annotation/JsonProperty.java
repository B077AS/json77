package io.github.b077as.json.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Configures how a field, record component, creator parameter or accessor appears in JSON. On a
 * no-argument method it adds a computed property; on a one-argument method it declares a setter.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT})
public @interface JsonProperty {

    enum Access {
        READ_WRITE,
        /** Appears in output, is never taken from input. */
        READ_ONLY,
        /** Is taken from input, never appears in output. */
        WRITE_ONLY
    }

    /** The JSON name; empty means the Java name after the naming strategy. */
    String value() default "";

    /** Other names accepted on input. */
    String[] aliases() default {};

    /** Fail if the input lacks this property or has {@code null} for it. */
    boolean required() default false;

    Access access() default Access.READ_WRITE;
}
