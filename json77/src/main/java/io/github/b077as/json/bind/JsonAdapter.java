package io.github.b077as.json.bind;

import io.github.b077as.json.JsonValue;

import java.util.Objects;
import java.util.function.Function;

/**
 * Manual serialization of one type. Register with {@code Json77.builder().adapter(...)}.
 *
 * <pre>{@code
 * .adapter(Money.class, JsonAdapter.asString(Money::toString, Money::parse))
 * }</pre>
 *
 * Neither method is called for {@code null}.
 */
public interface JsonAdapter<T> {

    JsonValue toJson(T value);

    T fromJson(JsonValue json);

    static <T> JsonAdapter<T> of(Function<? super T, ? extends JsonValue> writer,
                                 Function<? super JsonValue, ? extends T> reader) {
        Objects.requireNonNull(writer);
        Objects.requireNonNull(reader);
        return new JsonAdapter<T>() {
            @Override
            public JsonValue toJson(T value) {
                return writer.apply(value);
            }

            @Override
            public T fromJson(JsonValue json) {
                return reader.apply(json);
            }
        };
    }

    /** For types that are naturally a single string. */
    static <T> JsonAdapter<T> asString(Function<? super T, String> format, Function<String, ? extends T> parse) {
        return of(value -> JsonValue.of(format.apply(value)), json -> parse.apply(json.asString()));
    }
}
