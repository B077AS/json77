package io.github.b077as.json.spring.boot;

import org.springframework.boot.actuate.endpoint.OperationResponseBody;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.http.codec.CodecCustomizer;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.http.codec.json.JacksonJsonEncoder;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.util.MimeType;

/**
 * Keeps Actuator working. Its responses are Jackson-annotated types with a mapper of their own, which
 * Actuator attaches to a Jackson converter; so one is kept, and it handles nothing but those types.
 * Application data still goes through json77, and nothing from a request is ever read by it.
 */
@AutoConfiguration(after = Json77AutoConfiguration.class)
@ConditionalOnProperty(prefix = "json77", name = "enabled", matchIfMissing = true)
@ConditionalOnClass(name = {
    "org.springframework.boot.actuate.endpoint.OperationResponseBody",
    "tools.jackson.databind.json.JsonMapper"})
public class Json77ActuatorAutoConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {
        "org.springframework.http.converter.json.JacksonJsonHttpMessageConverter",
        "org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer"})
    static class ActuatorMvcConfiguration {

        @Bean
        @Order(100)
        ServerHttpMessageConvertersCustomizer json77ActuatorConverter() {
            return builder -> builder.addCustomConverter(new ActuatorOnlyConverter());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {
        "org.springframework.boot.http.codec.CodecCustomizer",
        "org.springframework.http.codec.json.JacksonJsonEncoder",
        "reactor.core.publisher.Flux"})
    static class ActuatorWebFluxConfiguration {

        @Bean
        @Order(100)
        CodecCustomizer json77ActuatorCodec() {
            return configurer -> configurer.customCodecs().register(new ActuatorOnlyEncoder());
        }
    }

    private static boolean isActuatorResponse(Class<?> type) {
        return OperationResponseBody.class.isAssignableFrom(type);
    }

    static final class ActuatorOnlyConverter extends JacksonJsonHttpMessageConverter {

        @Override
        public boolean canRead(ResolvableType type, MediaType mediaType) {
            return false;
        }

        @Override
        public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
            return isActuatorResponse(valueClass) && super.canWrite(type, valueClass, mediaType);
        }
    }

    static final class ActuatorOnlyEncoder extends JacksonJsonEncoder {

        @Override
        public boolean canEncode(ResolvableType type, MimeType mimeType) {
            return isActuatorResponse(type.toClass()) && super.canEncode(type, mimeType);
        }
    }
}
