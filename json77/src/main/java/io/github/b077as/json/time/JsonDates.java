package io.github.b077as.json.time;

import io.github.b077as.json.JsonException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the many ways dates show up in real JSON. It never guesses between day/month orders: a text
 * like {@code 03/04/2026} is rejected.
 *
 * <p>Understood: ISO-8601 (with {@code T} or a space, with or without seconds, fraction, offset and
 * {@code [Zone/Id]}), basic ISO ({@code 20261212T101530Z}), {@code yyyy/MM/dd}, RFC 1123, and English
 * month names ({@code 12 Dec 2026}, {@code December 12, 2026}).
 */
public final class JsonDates {

    /** No legitimate date is longer; checked before any parsing work is done. */
    private static final int MAX_LENGTH = 64;

    private static final String TIME = "(?:[Tt ](\\d{2}):?(\\d{2})(?::?(\\d{2})(?:[.,](\\d{1,9}))?)?"
            + "(?: ?([Zz]|UTC|GMT|[+-]\\d{2}(?::?\\d{2})?))?(?:\\[([A-Za-z0-9_+\\-/]{1,40})\\])?)?";
    private static final Pattern SEPARATED = Pattern.compile("(\\d{4})([-/.])(\\d{1,2})\\2(\\d{1,2})" + TIME);
    private static final Pattern BASIC = Pattern.compile("(\\d{4})()(\\d{2})(\\d{2})" + TIME);
    private static final Pattern AMBIGUOUS = Pattern.compile("\\d{1,2}[-/.]\\d{1,2}[-/.]\\d{2,4}.*");

    private static final List<DateTimeFormatter> ENGLISH = List.of(
            english("d MMM uuuu"), english("d MMMM uuuu"), english("MMM d, uuuu"), english("MMMM d, uuuu"),
            english("d-MMM-uuuu"));

    private JsonDates() {
    }

    private static DateTimeFormatter english(String pattern) {
        return new DateTimeFormatterBuilder().parseCaseInsensitive().appendPattern(pattern)
                .toFormatter(Locale.ENGLISH).withResolverStyle(java.time.format.ResolverStyle.STRICT);
    }

    private record Parsed(LocalDate date, LocalTime time, ZoneOffset offset, ZoneId zone) {

        LocalDateTime local() {
            return LocalDateTime.of(date, time == null ? LocalTime.MIDNIGHT : time);
        }

        ZonedDateTime zoned(ZoneId fallback) {
            if (zone != null) {
                return offset == null ? local().atZone(zone)
                        : ZonedDateTime.ofInstant(local().toInstant(offset), zone);
            }
            return local().atZone(offset != null ? offset : fallback);
        }
    }

    public static Instant parseInstant(String text, ZoneId defaultZone) {
        return parse(text).zoned(defaultZone).toInstant();
    }

    public static ZonedDateTime parseZonedDateTime(String text, ZoneId defaultZone) {
        return parse(text).zoned(defaultZone);
    }

    public static OffsetDateTime parseOffsetDateTime(String text, ZoneId defaultZone) {
        return parse(text).zoned(defaultZone).toOffsetDateTime();
    }

    /** A date without time. Text carrying a time is rejected rather than truncated. */
    public static LocalDate parseLocalDate(String text) {
        Parsed parsed = parse(text);
        if (parsed.time() != null) {
            throw new JsonException("expected a date without a time");
        }
        return parsed.date();
    }

    /** A date and time without zone. Text carrying a zone is rejected rather than dropped. */
    public static LocalDateTime parseLocalDateTime(String text) {
        Parsed parsed = parse(text);
        if (parsed.offset() != null || parsed.zone() != null) {
            throw new JsonException("expected a date and time without a zone");
        }
        return parsed.local();
    }

    /**
     * Interprets a number as time since 1970, telling seconds, milliseconds, microseconds and
     * nanoseconds apart by magnitude. Values below 10^11 are seconds (until the year 5138).
     */
    public static Instant fromEpoch(BigDecimal value) {
        BigDecimal magnitude = value.abs();
        int shift;
        if (magnitude.compareTo(new BigDecimal("1E11")) < 0) {
            shift = 0;
        } else if (magnitude.compareTo(new BigDecimal("1E14")) < 0) {
            shift = 3;
        } else if (magnitude.compareTo(new BigDecimal("1E17")) < 0) {
            shift = 6;
        } else {
            shift = 9;
        }
        return fromSeconds(value.movePointLeft(shift));
    }

    /** Seconds since 1970, fraction allowed. */
    public static Instant fromSeconds(BigDecimal seconds) {
        // Checked first: rounding something like 1e9999 would be needlessly expensive.
        if ((long) seconds.precision() - seconds.scale() > 19) {
            throw new JsonException("timestamp is out of range");
        }
        try {
            BigDecimal whole = seconds.setScale(0, RoundingMode.FLOOR);
            long nanos = seconds.subtract(whole).movePointRight(9).longValue();
            return Instant.ofEpochSecond(whole.longValueExact(), nanos);
        } catch (ArithmeticException | DateTimeException e) {
            throw new JsonException("timestamp is out of range");
        }
    }

    private static Parsed parse(String text) {
        if (text.length() > MAX_LENGTH) {
            throw new JsonException("date text is too long");
        }
        String trimmed = text.trim();
        try {
            Matcher matcher = SEPARATED.matcher(trimmed);
            if (!matcher.matches()) {
                matcher = BASIC.matcher(trimmed);
            }
            if (matcher.matches()) {
                return fromGroups(matcher);
            }
            if (AMBIGUOUS.matcher(trimmed).matches()) {
                throw new JsonException("ambiguous date (day/month order unknown); use @JsonFormat(pattern = ...)");
            }
            for (DateTimeFormatter formatter : ENGLISH) {
                try {
                    return new Parsed(LocalDate.parse(trimmed, formatter), null, null, null);
                } catch (DateTimeException ignored) {
                    // try the next one
                }
            }
            ZonedDateTime rfc = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME);
            return new Parsed(rfc.toLocalDate(), rfc.toLocalTime(), rfc.getOffset(), null);
        } catch (DateTimeException e) {
            // The JDK message repeats the input, so it is deliberately not passed on.
            throw new JsonException("unrecognized or impossible date");
        }
    }

    private static Parsed fromGroups(Matcher matcher) {
        LocalDate date = LocalDate.of(Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(3)),
                Integer.parseInt(matcher.group(4)));
        LocalTime time = null;
        ZoneOffset offset = null;
        ZoneId zone = null;
        if (matcher.group(5) != null) {
            String fraction = matcher.group(8);
            int nanos = fraction == null ? 0 : Integer.parseInt((fraction + "00000000").substring(0, 9));
            time = LocalTime.of(Integer.parseInt(matcher.group(5)), Integer.parseInt(matcher.group(6)),
                    matcher.group(7) == null ? 0 : Integer.parseInt(matcher.group(7)), nanos);
            String offsetText = matcher.group(9);
            if (offsetText != null) {
                offset = offsetText.length() == 1 || offsetText.equals("UTC") || offsetText.equals("GMT")
                        ? ZoneOffset.UTC : ZoneOffset.of(offsetText);
            }
            if (matcher.group(10) != null) {
                zone = ZoneId.of(matcher.group(10));
            }
        }
        return new Parsed(date, time, offset, zone);
    }
}
