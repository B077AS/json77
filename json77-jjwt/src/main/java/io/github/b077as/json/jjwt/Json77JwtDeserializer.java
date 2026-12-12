package io.github.b077as.json.jjwt;

import io.github.b077as.json.Json77;
import io.github.b077as.json.Limits;
import io.jsonwebtoken.io.AbstractDeserializer;

import java.io.Reader;
import java.util.Map;
import java.util.Objects;

/**
 * Reads JWT headers and claims with json77. A token's header is parsed before anyone has checked
 * its signature, so this is input from a stranger: the default is {@link Limits#strict()}, and a
 * claim that appears twice is rejected.
 */
public final class Json77JwtDeserializer extends AbstractDeserializer<Map<String, ?>> {

    private final Json77 json;

    /** Used by jjwt's service loading. */
    public Json77JwtDeserializer() {
        this(Limits.strict());
    }

    public Json77JwtDeserializer(Limits limits) {
        this.json = Json77.builder().limits(Objects.requireNonNull(limits)).build();
    }

    @Override
    @SuppressWarnings("unchecked")
    protected Map<String, ?> doDeserialize(Reader reader) {
        // Plain maps, lists, strings, numbers and booleans: no class is ever chosen by the token.
        return (Map<String, ?>) json.bind(json.parse(reader).asObject(), Object.class);
    }
}
