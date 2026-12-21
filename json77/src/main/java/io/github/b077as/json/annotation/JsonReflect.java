package io.github.b077as.json.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a type that is read or written as JSON, so that {@code json77-processor} can tell a GraalVM native image about it
 * and about every type it contains. Without the processor, or on a normal JVM, it does nothing.
 */
@Documented
@Retention(RetentionPolicy.CLASS)
@Target(ElementType.TYPE)
public @interface JsonReflect {
}
