package io.github.b077as.json.tools;

import io.github.b077as.json.Json;
import io.github.b077as.json.Json77;
import io.github.b077as.json.JsonArray;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonValue;

import java.lang.reflect.Type;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Masks passwords, tokens and the like before a document is logged.
 *
 * <pre>{@code
 * log.info("request {}", Redactor.defaults().and("iban").redact(body));
 * }</pre>
 *
 * It matches member names, so it cannot find a secret hidden under an unrelated name.
 */
public final class Redactor {

    private static final String MASK = "******";

    /** Matched anywhere inside a name. */
    private static final List<String> FRAGMENTS = List.of("password", "passwd", "secret", "token", "apikey",
            "authorization", "cookie", "privatekey", "creditcard", "cardnumber", "credential", "sessionid");
    /** Too short to match as fragments: the whole name must be this. */
    private static final Set<String> EXACT = Set.of("pwd", "pin", "cvv", "cvc", "ssn", "otp", "auth");

    private static final Redactor DEFAULTS = new Redactor(Set.of());

    private final Set<String> extra;

    private Redactor(Set<String> extra) {
        this.extra = extra;
    }

    public static Redactor defaults() {
        return DEFAULTS;
    }

    /**
     * The defaults, plus every {@code @JsonSecret} property of this type and of the types it
     * contains, under the names the default mapper uses:
     *
     * <pre>{@code
     * log.info("login {}", Redactor.forType(LoginRequest.class).redact(body));
     * }</pre>
     */
    public static Redactor forType(Type type) {
        return forType(Json.mapper(), type);
    }

    /** As {@link #forType(Type)}, with the member names of this mapper (its naming strategy, for example). */
    public static Redactor forType(Json77 mapper, Type type) {
        return DEFAULTS.and(mapper.secretNames(type).toArray(new String[0]));
    }

    /** Also masks members with these names. */
    public Redactor and(String... names) {
        Set<String> all = new LinkedHashSet<>(extra);
        for (String name : names) {
            all.add(normalize(name));
        }
        return new Redactor(all);
    }

    private static String normalize(String name) {
        return name.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
    }

    public boolean isSensitive(String name) {
        String normalized = normalize(name);
        return EXACT.contains(normalized) || extra.contains(normalized)
                || FRAGMENTS.stream().anyMatch(normalized::contains);
    }

    /** A masked copy; the argument is not changed. */
    public JsonValue redact(JsonValue value) {
        if (value instanceof JsonObject object) {
            JsonObject copy = new JsonObject();
            for (Map.Entry<String, JsonValue> entry : object) {
                copy.put(entry.getKey(), isSensitive(entry.getKey()) && !entry.getValue().isNull()
                        ? JsonValue.of(MASK) : redact(entry.getValue()));
            }
            return copy;
        }
        if (value instanceof JsonArray array) {
            JsonArray copy = new JsonArray();
            for (JsonValue item : array) {
                copy.add(redact(item));
            }
            return copy;
        }
        return value;
    }
}
