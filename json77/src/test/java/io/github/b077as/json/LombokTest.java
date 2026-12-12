package io.github.b077as.json;

import io.github.b077as.json.annotation.JsonIgnore;
import io.github.b077as.json.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.NonNull;
import lombok.Singular;
import lombok.Value;
import lombok.experimental.SuperBuilder;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** DTOs as they are commonly written with Lombok, and as records. */
class LombokTest {

    @Data
    static class Mutable {
        private String name;
        private int age;
        private boolean isAdmin;
    }

    @Data
    static class Mixed {
        private final String id;
        private String name;
    }

    @Value
    static class Immutable {
        @NonNull
        @JsonProperty("user_name")
        String name;
        int age;
    }

    @Value
    @Builder
    static class Built {
        String name;
        @Builder.Default
        int retries = 3;
        @Singular
        List<String> tags;
    }

    @Value
    @Builder
    static class Guarded {
        String name;
        @JsonIgnore
        @Builder.Default
        boolean admin = false;
        @JsonProperty(access = JsonProperty.Access.READ_ONLY)
        @Builder.Default
        String role = "user";
    }

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    static class BuiltWithNoArgs {
        private String name;
        @Builder.Default
        private int retries = 3;
    }

    @Getter
    @SuperBuilder
    static class Parent {
        private String a;
        @Builder.Default
        private int depth = 1;
    }

    @Getter
    @SuperBuilder
    static class Child extends Parent {
        private String b;
    }

    @Builder
    record Range(int from, int to) {
        Range {
            if (from > to) {
                throw new IllegalArgumentException("from is after to");
            }
        }
    }

    @Test
    void dataAndValue() {
        Mutable mutable = Json.read("{\"name\":\"a\",\"age\":1,\"isAdmin\":true}", Mutable.class);
        assertEquals("a", mutable.getName());
        // The JSON name is the field name. Jackson would call this one "admin".
        assertEquals("{\"name\":\"a\",\"age\":1,\"isAdmin\":true}", Json.write(mutable));

        Mixed mixed = Json.read("{\"id\":\"1\",\"name\":\"a\"}", Mixed.class);
        assertEquals("1", mixed.getId());
        assertEquals("a", mixed.getName());

        Immutable immutable = Json.read("{\"user_name\":\"a\",\"age\":2}", Immutable.class);
        assertEquals(new Immutable("a", 2), immutable);
        assertEquals("{\"user_name\":\"a\",\"age\":2}", Json.write(immutable));
        assertThrows(JsonBindException.class, () -> Json.read("{\"age\":2}", Immutable.class));
    }

    @Test
    void builderDefaultsApplyToAbsentMembers() {
        Built absent = Json.read("{\"name\":\"a\"}", Built.class);
        assertEquals(3, absent.getRetries());
        assertEquals(List.of(), absent.getTags());
        Built given = Json.read("{\"name\":\"a\",\"retries\":9,\"tags\":[\"x\",\"y\"]}", Built.class);
        assertEquals(9, given.getRetries());
        assertEquals(List.of("x", "y"), given.getTags());
        assertEquals(3, Json.read("{}", BuiltWithNoArgs.class).getRetries());
        assertThrows(JsonBindException.class, () -> Json.read("{\"tags\":null}", Built.class));
    }

    @Test
    void ignoreAndReadOnlyHoldOnTheBuilderRoute() {
        Guarded guarded = Json.read("{\"name\":\"a\",\"admin\":true,\"role\":\"root\"}", Guarded.class);
        assertFalse(guarded.isAdmin());
        assertEquals("user", guarded.getRole());
        // Builder methods that are not fields cannot be called from input.
        assertNull(Json.read("{\"build\":1,\"toString\":2}", Guarded.class).getName());
    }

    @Test
    void superBuilder() {
        Child child = Json.read("{\"a\":\"1\",\"b\":\"2\"}", Child.class);
        assertEquals("1", child.getA());
        assertEquals("2", child.getB());
        assertEquals(1, child.getDepth());
        assertEquals("{\"a\":\"1\",\"depth\":1,\"b\":\"2\"}", Json.write(child));
    }

    @Test
    void records() {
        assertEquals(new Range(1, 2), Json.read("{\"from\":1,\"to\":2}", Range.class));
        // A record is always built by its canonical constructor, so its checks run.
        assertThrows(JsonBindException.class, () -> Json.read("{\"from\":3,\"to\":2}", Range.class));
        // An absent primitive component is zero unless the property is required.
        assertEquals(new Range(0, 2), Json.read("{\"to\":2}", Range.class));
        assertThrows(JsonBindException.class,
                () -> Json.builder().failOnMissing().build().read("{\"to\":2}", Range.class));
    }
}
