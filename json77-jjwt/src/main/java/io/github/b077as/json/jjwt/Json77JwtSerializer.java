package io.github.b077as.json.jjwt;

import io.github.b077as.json.Json77;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.bind.JsonAdapter;
import io.jsonwebtoken.io.AbstractSerializer;
import io.jsonwebtoken.lang.Supplier;

import java.io.OutputStream;

/**
 * Writes JWT headers and claims with json77. Found by jjwt on its own when this module is on the
 * classpath (and {@code jjwt-gson} / {@code jjwt-jackson} are not).
 */
public final class Json77JwtSerializer<T> extends AbstractSerializer<T> {

    /** jjwt wraps sensitive JWK values in a Supplier, which has to be unwrapped to be written. */
    @SuppressWarnings("rawtypes")
    private static final Json77 JSON = Json77.builder()
            .adapter(Supplier.class, JsonAdapter.<Supplier>of(
                    supplier -> Json77JwtSerializer.tree(supplier.get()),
                    json -> {
                        throw new UnsupportedOperationException();
                    }))
            .build();

    private static JsonValue tree(Object value) {
        return JSON.toTree(value);
    }

    @Override
    protected void doSerialize(T value, OutputStream out) {
        JSON.write(value, out);
    }
}
