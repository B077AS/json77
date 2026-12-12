package io.github.b077as.json.spring;

import io.github.b077as.json.Json77;
import io.github.b077as.json.JsonBindException;
import io.github.b077as.json.JsonException;
import org.springframework.core.ResolvableType;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.AbstractSmartHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.http.converter.HttpMessageNotWritableException;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.lang.reflect.Type;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Objects;

/**
 * Reads and writes HTTP bodies with json77, for Spring MVC and for the blocking HTTP clients.
 *
 * <p>A response is serialized completely before the first byte is sent, so a serialization error
 * produces a proper error response instead of half a document.
 */
public class Json77HttpMessageConverter extends AbstractSmartHttpMessageConverter<Object> {

    private final Json77 json;

    public Json77HttpMessageConverter(Json77 json) {
        super(MediaType.APPLICATION_JSON, new MediaType("application", "*+json"));
        this.json = Objects.requireNonNull(json);
    }

    @Override
    protected boolean supports(Class<?> type) {
        return true;
    }

    @Override
    public boolean canRead(ResolvableType type, MediaType mediaType) {
        // The Class variant of the base class delegates here, so only the media type is checked.
        return canRead(mediaType);
    }

    @Override
    public boolean canWrite(ResolvableType type, Class<?> valueClass, MediaType mediaType) {
        return canWrite(mediaType);
    }

    @Override
    public Object read(ResolvableType type, HttpInputMessage input, Map<String, Object> hints) throws IOException {
        return read(type.getType(), input);
    }

    @Override
    protected Object readInternal(Class<?> type, HttpInputMessage input) throws IOException {
        return read((Type) type, input);
    }

    private Object read(Type type, HttpInputMessage input) throws IOException {
        Charset charset = charset(input);
        // A strict decoder: malformed bytes are an error, never silently replaced.
        Reader reader = new InputStreamReader(input.getBody(), charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT));
        try {
            return json.read(reader, type);
        } catch (JsonBindException e) {
            // Without a path the fault is in the Java type, not in what the client sent.
            if (e.path() == null) {
                throw new HttpMessageConversionException("JSON mapping of " + type + " failed: " + e.getMessage(), e);
            }
            throw new HttpMessageNotReadableException("JSON error: " + e.getMessage(), e, input);
        } catch (JsonException e) {
            throw new HttpMessageNotReadableException("JSON error: " + e.getMessage(), e, input);
        }
    }

    private Charset charset(HttpInputMessage input) {
        MediaType contentType = input.getHeaders().getContentType();
        Charset charset = contentType == null ? null : contentType.getCharset();
        if (charset == null || charset.equals(StandardCharsets.US_ASCII)) {
            return StandardCharsets.UTF_8;
        }
        if (!charset.name().startsWith("UTF-")) {
            throw new HttpMessageNotReadableException("JSON must be sent as UTF-8", input);
        }
        return charset;
    }

    @Override
    protected void writeInternal(Object value, ResolvableType type, HttpOutputMessage output,
                                 Map<String, Object> hints) throws IOException {
        byte[] body;
        try {
            body = json.writeBytes(value);
        } catch (JsonException e) {
            throw new HttpMessageNotWritableException("JSON error: " + e.getMessage(), e);
        }
        output.getHeaders().setContentLength(body.length);
        output.getBody().write(body);
    }
}
