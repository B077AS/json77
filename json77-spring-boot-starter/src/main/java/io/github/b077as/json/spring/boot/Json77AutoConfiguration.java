package io.github.b077as.json.spring.boot;

import io.github.b077as.json.Json77;
import io.github.b077as.json.spring.Json77Decoder;
import io.github.b077as.json.spring.Json77Encoder;
import io.github.b077as.json.spring.Json77HttpMessageConverter;
import io.github.b077as.json.spring.ProblemDetailMixin;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.http.codec.CodecCustomizer;
import org.springframework.boot.http.converter.autoconfigure.ClientHttpMessageConvertersCustomizer;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.util.ClassUtils;
import org.springframework.util.unit.DataSize;

/**
 * Makes json77 the JSON library of Spring MVC, WebFlux and the HTTP clients. Turn it off with
 * {@code json77.enabled=false}.
 */
@AutoConfiguration
@ConditionalOnProperty(prefix = "json77", name = "enabled", matchIfMissing = true)
@EnableConfigurationProperties(Json77Properties.class)
public class Json77AutoConfiguration {

    /** Boot's own Jackson customizers have order 0; a later one replaces the JSON converter. */
    private static final int AFTER_BOOT_DEFAULTS = 100;

    @Bean
    @ConditionalOnMissingBean
    public Json77 json77(Json77Properties properties, ObjectProvider<Json77BuilderCustomizer> customizers) {
        Json77.Builder builder = Json77.builder()
                .naming(properties.getNaming())
                .dates(properties.getDateStyle())
                .timeZone(properties.getTimeZone())
                .include(properties.getInclude())
                .limits(properties.getLimits().toLimits());
        if (properties.isPretty()) {
            builder.pretty();
        }
        if (properties.isLenientDates()) {
            builder.lenientDates();
        }
        if (properties.isFailOnUnknown()) {
            builder.failOnUnknown();
        }
        if (properties.isFailOnMissing()) {
            builder.failOnMissing();
        }
        if (properties.isIncludeGetters()) {
            builder.includeGetters();
        }
        if (properties.isGsonExposeOnly()) {
            builder.gsonExposeOnly();
        }
        if (properties.isLongsAsStrings()) {
            builder.longsAsStrings();
        }
        if (properties.isCaseInsensitiveEnums()) {
            builder.caseInsensitiveEnums();
        }
        if (properties.isCheckConstraints()) {
            builder.checkConstraints();
        }
        ClassLoader loader = getClass().getClassLoader();
        if (ClassUtils.isPresent("org.springframework.http.ProblemDetail", loader)) {
            builder.mixin(ClassUtils.resolveClassName("org.springframework.http.ProblemDetail", loader),
                    ProblemDetailMixin.class);
        }
        customizers.orderedStream().forEach(customizer -> customizer.customize(builder));
        return builder.build();
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {
        "org.springframework.http.converter.HttpMessageConverters",
        "org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer"})
    static class MessageConverterConfiguration {

        @Bean
        @Order(AFTER_BOOT_DEFAULTS)
        ServerHttpMessageConvertersCustomizer json77ServerConverter(Json77 json) {
            return builder -> builder.withJsonConverter(new Json77HttpMessageConverter(json));
        }

        @Bean
        @Order(AFTER_BOOT_DEFAULTS)
        ClientHttpMessageConvertersCustomizer json77ClientConverter(Json77 json) {
            return builder -> builder.withJsonConverter(new Json77HttpMessageConverter(json));
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = {
        "org.springframework.boot.http.codec.CodecCustomizer",
        "org.springframework.http.codec.CodecConfigurer",
        "reactor.core.publisher.Flux"})
    static class CodecConfiguration {

        @Bean
        @Order(AFTER_BOOT_DEFAULTS)
        CodecCustomizer json77Codecs(Json77 json, Environment environment) {
            DataSize limit = environment.getProperty("spring.http.codecs.max-in-memory-size", DataSize.class,
                    DataSize.ofKilobytes(256));
            return configurer -> {
                Json77Decoder decoder = new Json77Decoder(json);
                decoder.setMaxInMemorySize(Math.toIntExact(limit.toBytes()));
                configurer.defaultCodecs().jacksonJsonDecoder(decoder);
                configurer.defaultCodecs().jacksonJsonEncoder(new Json77Encoder(json));
            };
        }
    }
}
