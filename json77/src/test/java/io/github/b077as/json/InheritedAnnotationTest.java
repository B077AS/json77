package io.github.b077as.json;

import io.github.b077as.json.annotation.JsonIgnore;
import io.github.b077as.json.annotation.JsonProperty;
import io.github.b077as.json.annotation.JsonSecret;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Annotations on interface methods count however many interfaces lie between them and the class. */
class InheritedAnnotationTest {
    public interface Credentials {
        @JsonIgnore
        default String hash() { return null; }

        @JsonSecret
        default String token() { return null; }

        @JsonProperty("kind")
        default String type() { return "person"; }
    }

    public interface Person extends Credentials { }

    public interface Staff extends Person { }

    public record Account(String id, String hash, String token) implements Staff { }

    public static class Base implements Staff {
        public String id = "bean";

        @Override
        public String hash() { return "top-secret"; }
    }

    public static final class Sub extends Base { }

    private final Json77 json = Json77.builder().build();

    @Test
    void onARecord() {
        String written = json.write(new Account("ann", "top-secret", "also-secret"));
        assertEquals("{\"id\":\"ann\",\"token\":\"******\",\"kind\":\"person\"}", written);
    }

    @Test
    void onAClassAndItsSubclass() {
        for (Object value : new Object[] {new Base(), new Sub()}) {
            String written = json.write(value);
            assertEquals(false, written.contains("top-secret") || written.contains("hash"), written);
            assertEquals(true, written.contains("\"kind\":\"person\""), written);
        }
    }

    @Test
    void whatIsIgnoredIsNotReadEither() {
        Account read = json.read("{\"id\":\"ann\",\"hash\":\"injected\",\"token\":\"t\"}", Account.class);
        assertEquals(null, read.hash());
    }
}
