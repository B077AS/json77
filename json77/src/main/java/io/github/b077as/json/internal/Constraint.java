package io.github.b077as.json.internal;

import io.github.b077as.json.JsonBindException;

import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * One Jakarta (or javax) Bean Validation constraint, read by name so that neither API is needed, and
 * checked while binding, before the object is built. Only constraints of the default group are
 * enforced; the others are left to Bean Validation. Messages say what was expected and never repeat
 * the value.
 */
final class Constraint {

    private static final String JAKARTA = "jakarta.validation.constraints.";
    private static final String JAVAX = "javax.validation.constraints.";
    private static final Set<String> DEFAULT_GROUPS = Set.of("jakarta.validation.groups.Default",
            "javax.validation.groups.Default");

    private enum Kind { NOT_NULL, NOT_EMPTY, NOT_BLANK, SIZE, RANGE, PATTERN }

    private final Kind kind;
    private final long minSize;
    private final long maxSize;
    private final BigDecimal min;
    private final boolean minInclusive;
    private final BigDecimal max;
    private final boolean maxInclusive;
    private final Pattern pattern;
    /** The simple name of the annotation, for messages. */
    final String name;

    private Constraint(Kind kind, String name, long minSize, long maxSize, BigDecimal min, boolean minInclusive,
                       BigDecimal max, boolean maxInclusive, Pattern pattern) {
        this.kind = kind;
        this.name = name;
        this.minSize = minSize;
        this.maxSize = maxSize;
        this.min = min;
        this.minInclusive = minInclusive;
        this.max = max;
        this.maxInclusive = maxInclusive;
        this.pattern = pattern;
    }

    private static Constraint of(Kind kind, String name) {
        return new Constraint(kind, name, 0, Long.MAX_VALUE, null, true, null, true, null);
    }

    private static Constraint range(String name, BigDecimal min, boolean minInclusive, BigDecimal max,
                                    boolean maxInclusive) {
        return new Constraint(Kind.RANGE, name, 0, Long.MAX_VALUE, min, minInclusive, max, maxInclusive, null);
    }

    static boolean isConstraint(Annotation annotation) {
        String name = annotation.annotationType().getName();
        return name.startsWith(JAKARTA) || name.startsWith(JAVAX);
    }

    /**
     * The constraints among these annotations that apply to a property of this type. A constraint
     * that cannot apply to the type is an error, as it would be in Bean Validation.
     */
    static List<Constraint> compile(Collection<Annotation> annotations, Type type, String where) {
        List<Constraint> result = new ArrayList<>();
        for (Annotation annotation : annotations) {
            add(result, annotation, type, where);
        }
        return result;
    }

    private static void add(List<Constraint> result, Annotation annotation, Type type, String where) {
        String simple = annotation.annotationType().getSimpleName();
        if (simple.equals("List") && annotation.annotationType().getEnclosingClass() != null) {
            // The container of a repeated constraint, such as @Size.List.
            for (Annotation repeated : (Annotation[]) Foreign.value(annotation, "value")) {
                add(result, repeated, type, where);
            }
            return;
        }
        if (!inDefaultGroup(annotation)) {
            return;
        }
        Class<?> raw = valueClass(type);
        Constraint constraint = switch (simple) {
            case "NotNull" -> of(Kind.NOT_NULL, simple);
            case "NotEmpty" -> sized(of(Kind.NOT_EMPTY, simple), raw, where);
            case "NotBlank" -> text(of(Kind.NOT_BLANK, simple), raw, where);
            case "Size" -> {
                long low = ((Number) Foreign.value(annotation, "min")).longValue();
                long high = ((Number) Foreign.value(annotation, "max")).longValue();
                yield sized(new Constraint(Kind.SIZE, simple, low, high, null, true, null, true, null), raw, where);
            }
            case "Min" -> numeric(range(simple, BigDecimal.valueOf(longValue(annotation)), true, null, true),
                    raw, where);
            case "Max" -> numeric(range(simple, null, true, BigDecimal.valueOf(longValue(annotation)), true),
                    raw, where);
            case "DecimalMin" -> numeric(range(simple, decimal(annotation, where), inclusive(annotation), null,
                    true), raw, where);
            case "DecimalMax" -> numeric(range(simple, null, true, decimal(annotation, where),
                    inclusive(annotation)), raw, where);
            case "Positive" -> numeric(range(simple, BigDecimal.ZERO, false, null, true), raw, where);
            case "PositiveOrZero" -> numeric(range(simple, BigDecimal.ZERO, true, null, true), raw, where);
            case "Negative" -> numeric(range(simple, null, true, BigDecimal.ZERO, false), raw, where);
            case "NegativeOrZero" -> numeric(range(simple, null, true, BigDecimal.ZERO, true), raw, where);
            case "Pattern" -> text(new Constraint(Kind.PATTERN, simple, 0, Long.MAX_VALUE, null, true, null, true,
                    pattern(annotation, where)), raw, where);
            // The rest (@Email, @Future, @AssertTrue, custom ones...) are left to Bean Validation.
            default -> null;
        };
        if (constraint != null) {
            result.add(constraint);
        }
    }

    private static boolean inDefaultGroup(Annotation annotation) {
        Object groups = Foreign.value(annotation, "groups");
        if (!(groups instanceof Class<?>[] classes) || classes.length == 0) {
            return true;
        }
        for (Class<?> group : classes) {
            if (DEFAULT_GROUPS.contains(group.getName())) {
                return true;
            }
        }
        return false;
    }

    /** The type the constraint looks at: the content of an Optional. */
    private static Class<?> valueClass(Type type) {
        Class<?> raw = Types.raw(type);
        if (raw == Optional.class) {
            return Types.raw(Types.argumentsOf(type, Optional.class)[0]);
        }
        if (raw == OptionalInt.class) {
            return int.class;
        }
        if (raw == OptionalLong.class) {
            return long.class;
        }
        return raw == OptionalDouble.class ? double.class : raw;
    }

    private static JsonBindException misplaced(Constraint constraint, String where) {
        return new JsonBindException("@" + constraint.name + " does not apply to the type of " + where);
    }

    private static Constraint sized(Constraint constraint, Class<?> raw, String where) {
        if (CharSequence.class.isAssignableFrom(raw) || Collection.class.isAssignableFrom(raw)
                || Map.class.isAssignableFrom(raw) || raw.isArray() || raw == Object.class) {
            return constraint;
        }
        throw misplaced(constraint, where);
    }

    private static Constraint text(Constraint constraint, Class<?> raw, String where) {
        if (CharSequence.class.isAssignableFrom(raw) || raw == Object.class) {
            return constraint;
        }
        throw misplaced(constraint, where);
    }

    private static Constraint numeric(Constraint constraint, Class<?> raw, String where) {
        boolean number = raw.isPrimitive() && raw != boolean.class && raw != char.class
                || Number.class.isAssignableFrom(raw) || raw == Object.class;
        if (number) {
            return constraint;
        }
        throw misplaced(constraint, where);
    }

    private static long longValue(Annotation annotation) {
        return ((Number) Foreign.value(annotation, "value")).longValue();
    }

    private static BigDecimal decimal(Annotation annotation, String where) {
        try {
            return new BigDecimal(Foreign.text(annotation, "value"));
        } catch (NumberFormatException e) {
            throw new JsonBindException("invalid number in @" + annotation.annotationType().getSimpleName()
                    + " on " + where);
        }
    }

    private static boolean inclusive(Annotation annotation) {
        return !Boolean.FALSE.equals(Foreign.value(annotation, "inclusive"));
    }

    private static Pattern pattern(Annotation annotation, String where) {
        int flags = 0;
        Object declared = Foreign.value(annotation, "flags");
        if (declared instanceof Object[] values) {
            for (Object flag : values) {
                flags |= switch (((Enum<?>) flag).name()) {
                    case "UNIX_LINES" -> Pattern.UNIX_LINES;
                    case "CASE_INSENSITIVE" -> Pattern.CASE_INSENSITIVE;
                    case "COMMENTS" -> Pattern.COMMENTS;
                    case "MULTILINE" -> Pattern.MULTILINE;
                    case "DOTALL" -> Pattern.DOTALL;
                    case "UNICODE_CASE" -> Pattern.UNICODE_CASE;
                    case "CANON_EQ" -> Pattern.CANON_EQ;
                    default -> 0;
                };
            }
        }
        try {
            return Pattern.compile(Foreign.text(annotation, "regexp"), flags);
        } catch (PatternSyntaxException e) {
            throw new JsonBindException("invalid regular expression in @Pattern on " + where);
        }
    }

    // ------------------------------------------------------------------ checking

    /** What is wrong with the value, or null if it passes. */
    String violation(Object value) {
        Object checked = unwrap(value);
        if (checked == null) {
            return switch (kind) {
                case NOT_NULL -> "must not be null";
                case NOT_EMPTY -> "must not be empty";
                case NOT_BLANK -> "must not be blank";
                default -> null;
            };
        }
        // A property declared as Object can hold anything: a value of the wrong kind does not pass.
        return switch (kind) {
            case NOT_NULL -> null;
            case NOT_EMPTY -> size(checked) < 0 ? "must be a string, array or object"
                    : size(checked) == 0 ? "must not be empty" : null;
            case NOT_BLANK -> !(checked instanceof CharSequence text) ? "must be a string"
                    : blank(text) ? "must not be blank" : null;
            case SIZE -> size(checked) < 0 ? "must be a string, array or object" : sizeViolation(checked);
            case RANGE -> checked instanceof Number number ? range(number) : "must be a number";
            case PATTERN -> !(checked instanceof CharSequence text) ? "must be a string"
                    : Regex.run(pattern, text.toString(), true) ? null : "must match the pattern of this property";
        };
    }

    private static Object unwrap(Object value) {
        if (value instanceof Optional<?> optional) {
            return optional.orElse(null);
        }
        if (value instanceof OptionalInt optional) {
            return optional.isPresent() ? optional.getAsInt() : null;
        }
        if (value instanceof OptionalLong optional) {
            return optional.isPresent() ? optional.getAsLong() : null;
        }
        if (value instanceof OptionalDouble optional) {
            return optional.isPresent() ? optional.getAsDouble() : null;
        }
        return value;
    }

    private String sizeViolation(Object value) {
        long size = size(value);
        if (size >= minSize && size <= maxSize) {
            return null;
        }
        String unit = value instanceof CharSequence ? " characters" : value instanceof Map ? " members" : " elements";
        if (maxSize >= Integer.MAX_VALUE) {
            return "must have at least " + minSize + unit;
        }
        return minSize == 0 ? "must have at most " + maxSize + unit
                : "must have between " + minSize + " and " + maxSize + unit;
    }

    private static long size(Object value) {
        if (value instanceof CharSequence text) {
            return text.length();
        }
        if (value instanceof Collection<?> collection) {
            return collection.size();
        }
        if (value instanceof Map<?, ?> map) {
            return map.size();
        }
        if (value.getClass().isArray()) {
            return Array.getLength(value);
        }
        // A property declared as Object that holds a number or boolean has no size.
        return -1;
    }

    private static boolean blank(CharSequence text) {
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private String range(Number number) {
        int low = min == null ? 1 : compare(number, min);
        int high = max == null ? -1 : compare(number, max);
        boolean nan = number instanceof Double d && d.isNaN() || number instanceof Float f && f.isNaN();
        boolean tooLow = nan || min != null && (minInclusive ? low < 0 : low <= 0);
        boolean tooHigh = nan || max != null && (maxInclusive ? high > 0 : high >= 0);
        if (!tooLow && !tooHigh) {
            return null;
        }
        String lower = min == null ? null : (minInclusive ? "at least " : "greater than ") + min.toPlainString();
        String upper = max == null ? null : (maxInclusive ? "at most " : "less than ") + max.toPlainString();
        return "must be " + (lower != null && upper != null ? lower + " and " + upper
                : lower != null ? lower : upper);
    }

    private static int compare(Number number, BigDecimal bound) {
        if (number instanceof BigDecimal decimal) {
            return decimal.compareTo(bound);
        }
        if (number instanceof BigInteger integer) {
            return new BigDecimal(integer).compareTo(bound);
        }
        if (number instanceof Double || number instanceof Float) {
            double value = number.doubleValue();
            if (Double.isInfinite(value)) {
                return value > 0 ? 1 : -1;
            }
            return Double.isNaN(value) ? 0 : new BigDecimal(value).compareTo(bound);
        }
        return BigDecimal.valueOf(number.longValue()).compareTo(bound);
    }

    // ------------------------------------------------------------------ schema

    /** Adds what this constraint says to the JSON Schema of the property; true if it makes it required. */
    boolean describe(io.github.b077as.json.JsonObject schema, Type type) {
        Class<?> raw = valueClass(type);
        boolean text = CharSequence.class.isAssignableFrom(raw);
        boolean object = Map.class.isAssignableFrom(raw);
        String minKey = text ? "minLength" : object ? "minProperties" : "minItems";
        String maxKey = text ? "maxLength" : object ? "maxProperties" : "maxItems";
        switch (kind) {
            case NOT_NULL -> {
                return true;
            }
            case NOT_EMPTY -> {
                schema.put(minKey, 1);
                return true;
            }
            case NOT_BLANK -> {
                schema.put("minLength", 1);
                schema.put("pattern", "\\S");
                return true;
            }
            case SIZE -> {
                if (minSize > 0) {
                    schema.put(minKey, minSize);
                }
                if (maxSize < Integer.MAX_VALUE) {
                    schema.put(maxKey, maxSize);
                }
            }
            case RANGE -> {
                if (min != null) {
                    schema.put(minInclusive ? "minimum" : "exclusiveMinimum", min);
                }
                if (max != null) {
                    schema.put(maxInclusive ? "maximum" : "exclusiveMaximum", max);
                }
            }
            case PATTERN -> {
                // Java and ECMA regular expressions differ: the pattern is not copied into the schema.
            }
        }
        return false;
    }
}
