package io.github.b077as.json.tools;

import io.github.b077as.json.DuplicateKeys;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonParseException;
import io.github.b077as.json.Limits;
import io.github.b077as.json.ReadOptions;
import io.github.b077as.json.stream.JsonReader;
import io.github.b077as.json.stream.Token;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Lints a document for things that are valid JSON and still dangerous: values that other systems
 * will read differently, and names or text crafted to mislead.
 *
 * <pre>{@code
 * JsonInspector.inspect(payload).findings().forEach(System.out::println);
 * }</pre>
 */
public final class JsonInspector {

    private static final BigDecimal MAX_SAFE = BigDecimal.valueOf((1L << 53) - 1);
    private static final int MAX_FINDINGS = 200;

    public enum Code {
        /** The same member name twice: parsers disagree on which wins. */
        DUPLICATE_KEY,
        /** An integer that JavaScript and other double-based readers will round. */
        UNSAFE_INTEGER,
        /** A decimal that does not survive a round trip through a double. */
        PRECISION_LOSS,
        /** Too large or too small for a double. */
        NUMBER_OUT_OF_RANGE,
        /** Bidirectional control characters can make text display differently from what it is. */
        BIDI_CONTROL,
        /** Zero-width or NUL characters. */
        INVISIBLE_CHARACTER,
        /** {@code __proto__} and friends attack JavaScript consumers. */
        PROTOTYPE_KEY,
        /** Two names that differ only in case or Unicode form. */
        CONFUSABLE_KEYS
    }

    public record Finding(Code code, String path, String message) {
        @Override
        public String toString() {
            return code + " at " + path + ": " + message;
        }
    }

    /**
     * @param error  why the text is not acceptable JSON, or null
     * @param values number of values seen
     * @param depth  deepest nesting seen
     */
    public record Report(boolean parsed, String error, List<Finding> findings, long values, int depth) {
        public boolean clean() {
            return parsed && findings.isEmpty();
        }
    }

    private JsonInspector() {
    }

    public static Report inspect(String json) {
        return inspect(json, Limits.defaults());
    }

    public static Report inspect(String json, Limits limits) {
        List<Finding> findings = new ArrayList<>();
        long values = 0;
        int depth = 0;
        int deepest = 0;
        ReadOptions options = ReadOptions.defaults().withLimits(limits).withDuplicateKeys(DuplicateKeys.LAST_WINS);
        record Names(Set<String> exact, Set<String> folded) {
        }
        ArrayDeque<Names> objects = new ArrayDeque<>();
        try (JsonReader in = JsonReader.of(json, options)) {
            while (true) {
                switch (in.peek()) {
                    case BEGIN_OBJECT -> {
                        in.beginObject();
                        objects.push(new Names(new HashSet<>(), new HashSet<>()));
                        values++;
                        deepest = Math.max(deepest, ++depth);
                    }
                    case END_OBJECT -> {
                        in.endObject();
                        objects.pop();
                        depth--;
                    }
                    case BEGIN_ARRAY -> {
                        in.beginArray();
                        values++;
                        deepest = Math.max(deepest, ++depth);
                    }
                    case END_ARRAY -> {
                        in.endArray();
                        depth--;
                    }
                    case NAME -> {
                        String name = in.nextName();
                        String path = in.path();
                        Names names = objects.peek();
                        String folded = Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
                        if (!names.exact().add(name)) {
                            add(findings, Code.DUPLICATE_KEY, path, "member name appears twice");
                        } else if (!names.folded().add(folded)) {
                            add(findings, Code.CONFUSABLE_KEYS, path,
                                    "member name differs from another only in case or Unicode form");
                        }
                        if (name.equals("__proto__") || name.equals("constructor") || name.equals("prototype")) {
                            add(findings, Code.PROTOTYPE_KEY, path, "prototype pollution member name");
                        }
                        text(findings, name, path);
                    }
                    case STRING -> {
                        String value = in.nextString();
                        values++;
                        text(findings, value, in.path());
                    }
                    case NUMBER -> {
                        JsonNumber number = in.nextNumber();
                        values++;
                        number(findings, number, in.path());
                    }
                    case BOOLEAN -> {
                        in.nextBoolean();
                        values++;
                    }
                    case NULL -> {
                        in.nextNull();
                        values++;
                    }
                    case END_DOCUMENT -> {
                        return new Report(true, null, List.copyOf(findings), values, deepest);
                    }
                }
            }
        } catch (JsonParseException e) {
            return new Report(false, e.getMessage(), List.copyOf(findings), values, deepest);
        }
    }

    private static void add(List<Finding> findings, Code code, String path, String message) {
        if (findings.size() < MAX_FINDINGS) {
            findings.add(new Finding(code, path, message));
        }
    }

    private static void text(List<Finding> findings, String text, String path) {
        boolean bidi = false;
        boolean invisible = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            bidi |= c >= 0x202A && c <= 0x202E || c >= 0x2066 && c <= 0x2069;
            invisible |= c == 0 || c >= 0x200B && c <= 0x200D || c == 0x2060 || c == 0xFEFF;
        }
        if (bidi) {
            add(findings, Code.BIDI_CONTROL, path, "text contains bidirectional control characters");
        }
        if (invisible) {
            add(findings, Code.INVISIBLE_CHARACTER, path, "text contains invisible characters");
        }
    }

    private static void number(List<Finding> findings, JsonNumber number, String path) {
        BigDecimal exact = number.bigDecimalValue();
        double approximate = Double.parseDouble(number.text());
        if (Double.isInfinite(approximate) || approximate == 0 && exact.signum() != 0) {
            add(findings, Code.NUMBER_OUT_OF_RANGE, path, "number does not fit in a double");
        } else if (exact.stripTrailingZeros().scale() <= 0) {
            if (exact.abs().compareTo(MAX_SAFE) > 0) {
                add(findings, Code.UNSAFE_INTEGER, path, "integer beyond 2^53 will be rounded by many consumers");
            }
        } else if (BigDecimal.valueOf(approximate).compareTo(exact) != 0) {
            add(findings, Code.PRECISION_LOSS, path, "more precision than a double can hold");
        }
    }
}
