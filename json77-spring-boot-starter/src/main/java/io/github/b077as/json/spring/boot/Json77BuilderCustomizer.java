package io.github.b077as.json.spring.boot;

import io.github.b077as.json.Json77;

/**
 * Declare a bean of this type to configure the application's {@link Json77}, for example to register
 * adapters:
 *
 * <pre>{@code
 * @Bean
 * Json77BuilderCustomizer money() {
 *     return builder -> builder.adapter(Money.class, JsonAdapter.asString(Money::toString, Money::parse));
 * }
 * }</pre>
 */
@FunctionalInterface
public interface Json77BuilderCustomizer {
    void customize(Json77.Builder builder);
}
