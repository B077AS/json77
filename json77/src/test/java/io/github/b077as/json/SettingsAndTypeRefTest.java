package io.github.b077as.json;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SettingsAndTypeRefTest {

    public record User(String firstName, long id, String nickName) {
    }

    @Test
    void optionsCanBeSetFromText() {
        Json77 json = Json77.builder()
                .settings(Map.of("naming", "snake-case", "longsAsStrings", "true", "include", "non_null", "fail-on-unknown", "true"))
                .build();

        assertEquals("{\"first_name\":\"ann\",\"id\":\"1\"}", json.write(new User("ann", 1, null)));
        assertThrows(JsonBindException.class, () -> json.read("{\"other\":1}", User.class));
    }

    @Test
    void limitsCanBeSetFromText() {
        Json77 json = Json77.builder().set("limits.max-depth", "2").build();

        assertThrows(JsonLimitException.class, () -> json.parse("[[[1]]]"));
    }

    @Test
    void aMistypedSettingIsRefusedWithoutEchoingTheValue() {
        Json77.Builder builder = Json77.builder();

        assertThrows(IllegalArgumentException.class, () -> builder.set("fail-on-unknwon", "true"));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class, () -> builder.set("pretty", "hunter2"));
        assertTrue(!error.getMessage().contains("hunter2"), error.getMessage());
    }

    @Test
    void genericTypesCanBeBuiltWithoutASubclass() {
        TypeRef<List<User>> users = TypeRef.of(List.class, User.class);
        TypeRef<List<User>> captured = new TypeRef<>() {
        };
        byte[] bytes = "[{\"firstName\":\"ann\",\"id\":1}]".getBytes(StandardCharsets.UTF_8);

        assertEquals(captured.type(), users.type());
        assertEquals(users.type(), captured.type());
        assertEquals(captured.type().hashCode(), users.type().hashCode());
        assertEquals("ann", Json77.builder().build().read(bytes, users).get(0).firstName());
        assertEquals(1, ((List<?>) Json77.builder().build().read(bytes, users.type())).size());
        assertThrows(IllegalArgumentException.class, () -> TypeRef.of(Map.class, String.class));
    }
}
