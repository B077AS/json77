package io.github.b077as.json.annotation;

import io.github.b077as.json.bind.NamingStrategy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * How subtypes are told apart. By default the object carries a {@code "type"} member:
 * {@code {"type":"Circle","radius":2}}. With {@link #content} the value sits beside it, in an
 * envelope: {@code {"type":"CHAT_MESSAGE","payload":{...}}}.
 *
 * <pre>{@code
 * @JsonDiscriminator(content = "payload", names = NamingStrategy.SCREAMING_SNAKE_CASE)
 * sealed interface Event {}
 * record ChatMessage(String text) implements Event {}   // "CHAT_MESSAGE"
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface JsonDiscriminator {

    /** The member that names the subtype. */
    String value() default "type";

    /** The member that holds the value; empty means the members sit beside the discriminator. */
    String content() default "";

    /** How class names become type names, where {@link JsonTypeName} does not say. */
    NamingStrategy names() default NamingStrategy.AS_IS;
}
