package io.github.b077as.json.internal;

import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonObject;
import io.github.b077as.json.JsonValue;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * RFC 8785, the JSON Canonicalization Scheme: one byte sequence per document, for hashing and
 * signing.
 */
public final class Canonical {

    private Canonical() {
    }

    public static String write(JsonValue value) {
        StringBuilder out = new StringBuilder();
        write(value, out, 0);
        return out.toString();
    }

    private static void write(JsonValue value, StringBuilder out, int depth) {
        if (depth > io.github.b077as.json.Limits.HARD_MAX_DEPTH) {
            throw new JsonException("nested too deeply");
        }
        switch (value.kind()) {
            case NULL, BOOLEAN -> out.append(value.toString());
            case STRING -> string(value.asString(), out);
            case NUMBER -> out.append(number(value.asNumber()));
            case ARRAY -> {
                out.append('[');
                boolean first = true;
                for (JsonValue item : value.asArray()) {
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    write(item, out, depth + 1);
                }
                out.append(']');
            }
            case OBJECT -> {
                JsonObject object = value.asObject();
                List<String> names = new ArrayList<>(object.names());
                // String order is UTF-16 code unit order, exactly what RFC 8785 asks for.
                Collections.sort(names);
                out.append('{');
                boolean first = true;
                for (String name : names) {
                    if (!first) {
                        out.append(',');
                    }
                    first = false;
                    string(name, out);
                    out.append(':');
                    write(object.get(name), out, depth + 1);
                }
                out.append('}');
            }
        }
    }

    private static void string(String text, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                default -> {
                    if (c < 0x20) {
                        out.append("\\u00").append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 15, 16));
                    } else if (Character.isHighSurrogate(c) && i + 1 < text.length()
                            && Character.isLowSurrogate(text.charAt(i + 1))) {
                        out.append(c).append(text.charAt(++i));
                    } else if (Character.isSurrogate(c)) {
                        throw new JsonException("an unpaired surrogate cannot be canonicalized");
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    /**
     * RFC 8785 numbers are IEEE doubles, so a decimal is rounded as the RFC requires. An integer that
     * would change (such as a 64-bit id) is rejected: two different ids must not sign the same.
     */
    private static String number(JsonNumber number) {
        double value = number.doubleValue();
        if (!Double.isFinite(value)) {
            throw new JsonException("NaN and Infinity cannot be canonicalized");
        }
        String text = format(value);
        if (number.isIntegerLiteral() && new BigDecimal(text).compareTo(number.bigDecimalValue()) != 0) {
            throw new JsonException("an integer has more digits than a double holds: send it as a string to sign it");
        }
        if (value == 0 && number.bigDecimalValue().signum() != 0) {
            throw new JsonException("a number is too small for a double");
        }
        return text;
    }

    /** ECMAScript {@code Number.prototype.toString}. */
    public static String format(double value) {
        if (value == 0) {
            return "0";
        }
        if (value < 0) {
            return "-" + format(-value);
        }
        BigDecimal shortest = shortest(value).stripTrailingZeros();
        String digits = shortest.unscaledValue().toString();
        int k = digits.length();
        int n = k - shortest.scale();
        if (k <= n && n <= 21) {
            return digits + "0".repeat(n - k);
        }
        if (0 < n && n <= 21) {
            return digits.substring(0, n) + "." + digits.substring(n);
        }
        if (-6 < n && n <= 0) {
            return "0." + "0".repeat(-n) + digits;
        }
        int exponent = n - 1;
        String mantissa = k == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
        return mantissa + "e" + (exponent < 0 ? "-" : "+") + Math.abs(exponent);
    }

    /** The shortest decimal that reads back as {@code value}; the closest one if several are. */
    private static BigDecimal shortest(double value) {
        BigDecimal exact = new BigDecimal(value);
        for (int precision = 1; precision < 17; precision++) {
            for (RoundingMode mode : new RoundingMode[] {RoundingMode.HALF_EVEN, RoundingMode.DOWN, RoundingMode.UP}) {
                BigDecimal candidate = exact.round(new MathContext(precision, mode));
                if (Double.parseDouble(candidate.toString()) == value) {
                    return candidate;
                }
            }
        }
        return exact.round(new MathContext(17, RoundingMode.HALF_EVEN));
    }
}
