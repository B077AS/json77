package io.github.b077as.json.spring;

import io.github.b077as.json.Json77;
import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonLimitException;
import io.github.b077as.json.stream.JsonFramer;
import org.reactivestreams.Publisher;
import org.springframework.core.ResolvableType;
import org.springframework.core.codec.AbstractDecoder;
import org.springframework.core.codec.DecodingException;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.core.io.buffer.DataBufferLimitException;
import org.springframework.core.io.buffer.DataBufferUtils;
import org.springframework.http.MediaType;
import org.springframework.util.MimeType;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * WebFlux decoder. A {@code Mono<T>} body is collected (up to the in-memory limit) and parsed; a
 * {@code Flux<T>} body is cut into elements as it arrives and each one goes through the same parser.
 */
public class Json77Decoder extends AbstractDecoder<Object> {

    private static final MimeType[] TYPES = {
        MediaType.APPLICATION_JSON, new MediaType("application", "*+json"), MediaType.APPLICATION_NDJSON};

    private final Json77 json;
    private int maxInMemorySize = 256 * 1024;

    public Json77Decoder(Json77 json) {
        super(TYPES);
        this.json = Objects.requireNonNull(json);
    }

    /** Largest body for a single value, or largest single element of a stream, in bytes. */
    public void setMaxInMemorySize(int bytes) {
        this.maxInMemorySize = bytes;
    }

    @Override
    public boolean canDecode(ResolvableType elementType, MimeType mimeType) {
        Class<?> raw = elementType.toClass();
        return super.canDecode(elementType, mimeType) && !CharSequence.class.isAssignableFrom(raw)
                && !DataBuffer.class.isAssignableFrom(raw) && raw != byte[].class;
    }

    @Override
    public Mono<Object> decodeToMono(Publisher<DataBuffer> input, ResolvableType elementType, MimeType mimeType,
                                     Map<String, Object> hints) {
        return DataBufferUtils.join(input, maxInMemorySize).map(Json77Decoder::drain).map(bytes -> {
            try {
                return json.read(new ByteArrayInputStream(bytes), elementType.getType());
            } catch (JsonException e) {
                throw failure(e);
            }
        });
    }

    @Override
    public Flux<Object> decode(Publisher<DataBuffer> input, ResolvableType elementType, MimeType mimeType,
                               Map<String, Object> hints) {
        boolean lines = mimeType != null && MediaType.APPLICATION_NDJSON.isCompatibleWith(mimeType)
                && !mimeType.isWildcardType() && !mimeType.isWildcardSubtype();
        return Flux.defer(() -> {
            Splitter splitter = new Splitter(lines
                    ? JsonFramer.values(json.readOptions().limits())
                    : JsonFramer.auto(json.readOptions().limits()));
            return Flux.from(input)
                    // Copy and release at once: nothing that can fail ever holds a pooled buffer, so
                    // an error cannot lead to a buffer being released twice or never.
                    .map(Json77Decoder::drain)
                    .concatMapIterable(splitter::accept)
                    .concatWith(Flux.defer(() -> Flux.fromIterable(splitter.finish())))
                    .map(text -> {
                        try {
                            return json.bind(json.parse(text), elementType.getType());
                        } catch (JsonException e) {
                            throw failure(e);
                        }
                    });
        });
    }

    private static byte[] drain(DataBuffer buffer) {
        byte[] bytes = new byte[buffer.readableByteCount()];
        buffer.read(bytes);
        DataBufferUtils.release(buffer);
        return bytes;
    }

    private static DecodingException failure(JsonException e) {
        return new DecodingException("JSON error: " + e.getMessage(), e);
    }

    /** Turns buffers into complete JSON texts. One per subscription. */
    private final class Splitter {
        private final JsonFramer framer;
        private final CharsetDecoder utf8 = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT);
        /** Bytes of a character cut in two by a buffer boundary. */
        private byte[] carried = new byte[0];
        private long sinceLastElement;

        Splitter(JsonFramer framer) {
            this.framer = framer;
        }

        List<String> accept(byte[] chunk) {
            int length = chunk.length;
            byte[] bytes = new byte[carried.length + length];
            System.arraycopy(carried, 0, bytes, 0, carried.length);
            System.arraycopy(chunk, 0, bytes, carried.length, length);

            ByteBuffer source = ByteBuffer.wrap(bytes);
            CharBuffer target = CharBuffer.allocate(bytes.length + 1);
            CoderResult result = utf8.decode(source, target, false);
            if (result.isError()) {
                throw new DecodingException("JSON error: input is not valid UTF-8");
            }
            carried = new byte[source.remaining()];
            source.get(carried);
            target.flip();
            try {
                List<String> complete = framer.feed(target);
                sinceLastElement = complete.isEmpty() ? sinceLastElement + length : 0;
                if (sinceLastElement > maxInMemorySize) {
                    throw new DataBufferLimitException("Exceeded limit on max bytes per element: " + maxInMemorySize);
                }
                return complete;
            } catch (JsonLimitException e) {
                throw new DecodingException("JSON error: " + e.getMessage(), e);
            } catch (JsonException e) {
                throw failure(e);
            }
        }

        List<String> finish() {
            if (carried.length > 0) {
                throw new DecodingException("JSON error: input is not valid UTF-8");
            }
            try {
                return framer.finish();
            } catch (JsonException e) {
                throw failure(e);
            }
        }
    }
}
