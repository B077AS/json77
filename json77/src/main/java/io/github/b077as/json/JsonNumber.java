package io.github.b077as.json;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Objects;

/**
 * A JSON number, kept exactly as written and converted only when asked. Nothing is rounded or
 * truncated behind your back. Two numbers are equal when they are numerically equal, so {@code 1},
 * {@code 1.0} and {@code 1e0} are the same value.
 */
public final class JsonNumber implements JsonValue {

    /** Longest integer (in digits) that will be expanded to a {@link BigInteger}. */
    private static final int MAX_BIG_INTEGER_DIGITS = 10_000;

    private final String text;

    private JsonNumber(String text) {
        this.text = text;
    }

    public static JsonNumber of(long value) {
        return new JsonNumber(Long.toString(value));
    }

    public static JsonNumber of(double value) {
        if (!Double.isFinite(value)) {
            throw new JsonException("NaN and Infinity are not JSON numbers");
        }
        return new JsonNumber(Double.toString(value));
    }

    public static JsonNumber of(float value) {
        if (!Float.isFinite(value)) {
            throw new JsonException("NaN and Infinity are not JSON numbers");
        }
        return new JsonNumber(Float.toString(value));
    }

    public static JsonNumber of(BigDecimal value) {
        return new JsonNumber(value.toString());
    }

    public static JsonNumber of(BigInteger value) {
        return new JsonNumber(value.toString());
    }

    /**
     * Wraps number text. Accepts the JSON number grammar plus {@code NaN}, {@code Infinity} and
     * {@code -Infinity} (which only the JSON5 reader produces).
     */
    public static JsonNumber parse(String text) {
        Objects.requireNonNull(text, "text");
        if (!isJsonNumber(text) && !isNonFiniteText(text)) {
            throw new JsonException("not a JSON number");
        }
        return new JsonNumber(text);
    }

    /** Whether the text matches the RFC 8259 number grammar. Linear time, no regular expressions. */
    public static boolean isJsonNumber(CharSequence s) {
        int n = s.length();
        int i = 0;
        if (i < n && s.charAt(i) == '-') {
            i++;
        }
        if (i >= n) {
            return false;
        }
        if (s.charAt(i) == '0') {
            i++;
        } else {
            int start = i;
            i = skipDigits(s, i);
            if (i == start) {
                return false;
            }
        }
        if (i < n && s.charAt(i) == '.') {
            int start = ++i;
            i = skipDigits(s, i);
            if (i == start) {
                return false;
            }
        }
        if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
            i++;
            if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) {
                i++;
            }
            int start = i;
            i = skipDigits(s, i);
            if (i == start) {
                return false;
            }
        }
        return i == n;
    }

    private static int skipDigits(CharSequence s, int i) {
        while (i < s.length() && s.charAt(i) >= '0' && s.charAt(i) <= '9') {
            i++;
        }
        return i;
    }

    private static boolean isNonFiniteText(String s) {
        return s.equals("NaN") || s.equals("Infinity") || s.equals("-Infinity");
    }

    @Override
    public Kind kind() {
        return Kind.NUMBER;
    }

    @Override
    public JsonNumber asNumber() {
        return this;
    }

    /** The number as it appeared in the input. */
    public String text() {
        return text;
    }

    public boolean isFinite() {
        return !isNonFiniteText(text);
    }

    /** Whether it was written without a fraction or exponent. */
    public boolean isIntegerLiteral() {
        if (!isFinite()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '.' || c == 'e' || c == 'E') {
                return false;
            }
        }
        return true;
    }

    public BigDecimal bigDecimalValue() {
        if (!isFinite()) {
            throw new JsonException("number is not finite");
        }
        try {
            return new BigDecimal(text);
        } catch (NumberFormatException e) {
            throw new JsonException("number is out of range");
        }
    }

    public BigInteger bigIntegerValue() {
        BigDecimal decimal = bigDecimalValue();
        if ((long) decimal.precision() - decimal.scale() > MAX_BIG_INTEGER_DIGITS) {
            throw new JsonException("number is too large for an integer");
        }
        try {
            return decimal.toBigIntegerExact();
        } catch (ArithmeticException e) {
            throw new JsonException("number is not an integer");
        }
    }

    /** An optional minus and at most 18 digits: certainly fits a long, no BigDecimal needed. */
    private boolean isSmallInteger() {
        int length = text.length();
        int start = length > 0 && text.charAt(0) == '-' ? 1 : 0;
        if (length == start || length - start > 18) {
            return false;
        }
        for (int i = start; i < length; i++) {
            if (text.charAt(i) < '0' || text.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    public long longValue() {
        if (isSmallInteger()) {
            return Long.parseLong(text);
        }
        try {
            return bigDecimalValue().longValueExact();
        } catch (ArithmeticException e) {
            throw new JsonException("number does not fit in a long without loss");
        }
    }

    public int intValue() {
        if (isSmallInteger()) {
            long value = Long.parseLong(text);
            if (value < Integer.MIN_VALUE || value > Integer.MAX_VALUE) {
                throw new JsonException("number does not fit in an int without loss");
            }
            return (int) value;
        }
        try {
            return bigDecimalValue().intValueExact();
        } catch (ArithmeticException e) {
            throw new JsonException("number does not fit in an int without loss");
        }
    }

    /** The nearest double. Throws if the magnitude is too large to represent. */
    public double doubleValue() {
        double value = Double.parseDouble(text);
        if (Double.isInfinite(value) && isFinite()) {
            throw new JsonException("number is out of range for a double");
        }
        return value;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof JsonNumber number)) {
            return false;
        }
        if (text.equals(number.text)) {
            return true;
        }
        if (!isFinite() || !number.isFinite()) {
            return false;
        }
        return bigDecimalValue().compareTo(number.bigDecimalValue()) == 0;
    }

    @Override
    public int hashCode() {
        return isFinite() ? bigDecimalValue().stripTrailingZeros().hashCode() : text.hashCode();
    }

    @Override
    public String toString() {
        return text;
    }
}
