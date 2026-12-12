package io.github.b077as.json.spring;

import io.github.b077as.json.Json77;
import io.github.b077as.json.JsonException;
import org.reactivestreams.Publisher;
import org.springframework.core.ResolvableType;
import org.springframework.core.codec.AbstractEncoder;
import org.springframework.core.codec.EncodingException;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferFactory;
import org.springframework.http.MediaType;
import org.springframework.http.codec.HttpMessageEncoder;
import org.springframework.util.MimeType;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * WebFlux encoder: a {@code Flux} becomes a JSON array, written element by element, or one line per
 * element for NDJSON. Also used for the data of server-sent events.
 */
public class Json77Encoder extends AbstractEncoder<Object> implements HttpMessageEncoder<Object> {

    private static final MimeType[] TYPES = {
        MediaType.APPLICATION_JSON, new MediaType("application", "*+json"), MediaType.APPLICATION_NDJSON};

    private final Json77 json;
    /** Line-based framing (NDJSON, server-sent events) needs one line per value. */
    private final Json77 compact;

    public Json77Encoder(Json77 json) {
        super(TYPES);
        this.json = Objects.requireNonNull(json);
        this.compact = json.writeOptions().isPretty()
                ? json.toBuilder().format(json.writeOptions().withIndent("")).build()
                : json;
    }

    @Override
    public boolean canEncode(ResolvableType elementType, MimeType mimeType) {
        Class<?> raw = elementType.toClass();
        return super.canEncode(elementType, mimeType) && !CharSequence.class.isAssignableFrom(raw)
                && !DataBuffer.class.isAssignableFrom(raw) && raw != byte[].class;
    }

    @Override
    public Flux<DataBuffer> encode(Publisher<?> input, DataBufferFactory factory, ResolvableType elementType,
                                   MimeType mimeType, Map<String, Object> hints) {
        if (input instanceof Mono<?> single) {
            return single.map(value -> buffer(factory, json, value, "", "")).flux();
        }
        if (mimeType != null && MediaType.APPLICATION_NDJSON.equalsTypeAndSubtype(mimeType)) {
            return Flux.from(input).map(value -> buffer(factory, compact, value, "", "\n"));
        }
        return Flux.defer(() -> {
            AtomicBoolean first = new AtomicBoolean(true);
            return Flux.from(input)
                    .map(value -> buffer(factory, json, value, first.getAndSet(false) ? "[" : ",", ""))
                    .concatWith(Mono.fromSupplier(() -> wrap(factory, first.get() ? "[]" : "]")));
        });
    }

    @Override
    public DataBuffer encodeValue(Object value, DataBufferFactory factory, ResolvableType valueType,
                                  MimeType mimeType, Map<String, Object> hints) {
        return buffer(factory, compact, value, "", "");
    }

    private static DataBuffer buffer(DataBufferFactory factory, Json77 mapper, Object value, String before,
                                     String after) {
        try {
            return wrap(factory, before + mapper.write(value) + after);
        } catch (JsonException e) {
            throw new EncodingException("JSON error: " + e.getMessage(), e);
        }
    }

    private static DataBuffer wrap(DataBufferFactory factory, String text) {
        return factory.wrap(text.getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public List<MediaType> getStreamingMediaTypes() {
        return List.of(MediaType.APPLICATION_NDJSON);
    }
}
