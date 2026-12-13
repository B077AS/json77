package io.github.b077as.json.spring;

import io.github.b077as.json.Json77;
import io.github.b077as.json.spring.boot.Json77ActuatorAutoConfiguration;
import io.github.b077as.json.spring.boot.Json77AutoConfiguration;
import io.github.b077as.json.spring.boot.Json77BuilderCustomizer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.http.codec.CodecCustomizer;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/** The starter must start whatever the application does or does not have. */
class AutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withConfiguration(
            AutoConfigurations.of(Json77AutoConfiguration.class, Json77ActuatorAutoConfiguration.class));

    @Test
    void worksWithoutJacksonAndActuator() {
        runner.withClassLoader(new FilteredClassLoader("tools.jackson", "com.fasterxml", "org.springframework.boot.actuate"))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(Json77.class);
                    assertThat(context).hasBean("json77ServerConverter").hasBean("json77Codecs");
                    assertThat(context).doesNotHaveBean("json77ActuatorConverter");
                });
    }

    @Test
    void worksWithoutReactor() {
        runner.withClassLoader(new FilteredClassLoader("reactor"))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(Json77.class).hasBean("json77ServerConverter");
                    assertThat(context).doesNotHaveBean(CodecCustomizer.class);
                });
    }

    @Test
    void worksWithoutAnyWebStack() {
        runner.withClassLoader(new FilteredClassLoader("org.springframework.http", "org.springframework.web",
                        "org.springframework.boot.http", "reactor", "tools.jackson"))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(Json77.class));
    }

    @Test
    void canBeTurnedOff() {
        runner.withPropertyValues("json77.enabled=false")
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(Json77.class)
                        .doesNotHaveBean("json77ActuatorConverter"));
    }

    @Test
    void yourOwnBeanAndCustomizersWin() {
        Json77 own = Json77.builder().pretty().build();
        runner.withBean(Json77.class, () -> own)
                .run(context -> assertThat(context.getBean(Json77.class)).isSameAs(own));
        runner.withBean(Json77BuilderCustomizer.class, () -> builder -> builder.sortKeys())
                .withPropertyValues("json77.pretty=true", "json77.limits.max-depth=3")
                .run(context -> {
                    Json77 json = context.getBean(Json77.class);
                    assertThat(json.writeOptions().sortKeys()).isTrue();
                    assertThat(json.writeOptions().isPretty()).isTrue();
                    assertThat(json.readOptions().limits().maxDepth()).isEqualTo(3);
                });
    }

    enum Level { LOW, HIGH }

    @Test
    void newReadingSwitchesAreProperties() {
        runner.withPropertyValues("json77.case-insensitive-enums=true", "json77.include=non_default")
                .run(context -> assertThat(context.getBean(Json77.class).read("\"high\"", Level.class))
                        .isEqualTo(Level.HIGH));
    }
}
