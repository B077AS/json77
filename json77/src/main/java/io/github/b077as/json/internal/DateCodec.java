package io.github.b077as.json.internal;

import io.github.b077as.json.JsonException;
import io.github.b077as.json.JsonNumber;
import io.github.b077as.json.JsonString;
import io.github.b077as.json.JsonValue;
import io.github.b077as.json.annotation.JsonFormat;
import io.github.b077as.json.bind.DateStyle;
import io.github.b077as.json.time.JsonDates;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ConcurrentHashMap;

/** java.time, java.util and java.sql dates. */
final class DateCodec {

    private static final int MAX_LENGTH = 64;

    private static final Set<Class<?>> TEMPORAL = Set.of(Instant.class, LocalDate.class, LocalDateTime.class,
            LocalTime.class, OffsetDateTime.class, OffsetTime.class, ZonedDateTime.class, Year.class,
            YearMonth.class, MonthDay.class, Duration.class, Period.class);

    /** Patterns come from annotations, never from input, so this cache stays small. */
    private static final ConcurrentHashMap<String, DateTimeFormatter> PATTERNS = new ConcurrentHashMap<>();

    private DateCodec() {
    }

    static boolean handles(Class<?> type) {
        return TEMPORAL.contains(type) || Date.class.isAssignableFrom(type) || Calendar.class.isAssignableFrom(type);
    }

    private static DateStyle style(JsonFormat format, BindConfig config) {
        return format != null && format.date() != DateStyle.DEFAULT ? format.date() : config.dateStyle;
    }

    private static DateTimeFormatter formatter(JsonFormat format) {
        return PATTERNS.computeIfAbsent(format.pattern(), p -> DateTimeFormatter.ofPattern(p, Locale.ROOT));
    }

    private static ZoneId zone(JsonFormat format, BindConfig config) {
        return format != null && !format.zone().isEmpty() ? ZoneId.of(format.zone()) : config.zone;
    }

    private static boolean isSql(Class<?> type) {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            if (c.getName().startsWith("java.sql.")) {
                return true;
            }
        }
        return false;
    }

    static JsonValue write(Object value, JsonFormat format, BindConfig config) {
        Object temporal = value;
        if (value instanceof Date date) {
            if (isSql(value.getClass())) {
                temporal = SqlDates.toTemporal(date);
            } else {
                temporal = Instant.ofEpochMilli(date.getTime());
            }
        } else if (value instanceof GregorianCalendar calendar) {
            temporal = calendar.toZonedDateTime();
        } else if (value instanceof Calendar calendar) {
            temporal = calendar.toInstant().atZone(calendar.getTimeZone().toZoneId());
        }
        try {
            if (format != null && !format.pattern().isEmpty()) {
                TemporalAccessor accessor = (TemporalAccessor) temporal;
                if (accessor instanceof Instant instant) {
                    accessor = instant.atZone(zone(format, config));
                } else if (!format.zone().isEmpty() && accessor instanceof OffsetDateTime offset) {
                    accessor = offset.atZoneSameInstant(ZoneId.of(format.zone()));
                } else if (!format.zone().isEmpty() && accessor instanceof ZonedDateTime zoned) {
                    accessor = zoned.withZoneSameInstant(ZoneId.of(format.zone()));
                }
                return new JsonString(formatter(format).format(accessor));
            }
            DateStyle style = style(format, config);
            if (style == DateStyle.EPOCH_MILLIS || style == DateStyle.EPOCH_SECONDS) {
                Instant instant = temporal instanceof Instant i ? i
                        : temporal instanceof OffsetDateTime o ? o.toInstant()
                        : temporal instanceof ZonedDateTime z ? z.toInstant()
                        : null;
                if (instant != null) {
                    if (style == DateStyle.EPOCH_MILLIS) {
                        return JsonNumber.of(instant.toEpochMilli());
                    }
                    if (instant.getNano() == 0) {
                        return JsonNumber.of(instant.getEpochSecond());
                    }
                    BigDecimal seconds = BigDecimal.valueOf(instant.getEpochSecond())
                            .add(BigDecimal.valueOf(instant.getNano(), 9)).stripTrailingZeros();
                    return JsonNumber.parse(seconds.toPlainString());
                }
            }
            return new JsonString(iso(temporal));
        } catch (DateTimeException | ArithmeticException e) {
            throw new JsonException("cannot format this " + value.getClass().getSimpleName()
                    + " with the configured format", e);
        }
    }

    private static String iso(Object value) {
        if (value instanceof LocalDateTime v) {
            return DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(v);
        }
        if (value instanceof LocalTime v) {
            return DateTimeFormatter.ISO_LOCAL_TIME.format(v);
        }
        if (value instanceof OffsetDateTime v) {
            return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(v);
        }
        if (value instanceof OffsetTime v) {
            return DateTimeFormatter.ISO_OFFSET_TIME.format(v);
        }
        if (value instanceof ZonedDateTime v) {
            return DateTimeFormatter.ISO_ZONED_DATE_TIME.format(v);
        }
        return value.toString();
    }

    static Object read(JsonValue json, Class<?> target, JsonFormat format, BindConfig config) {
        boolean pointInTime = target == Instant.class || target == OffsetDateTime.class
                || target == ZonedDateTime.class
                || Calendar.class.isAssignableFrom(target)
                || Date.class.isAssignableFrom(target) && !isSql(target)
                || target.getName().equals("java.sql.Timestamp");
        try {
            if (json instanceof JsonNumber number) {
                DateStyle style = style(format, config);
                Instant instant;
                if (pointInTime && style == DateStyle.EPOCH_MILLIS) {
                    instant = JsonDates.fromSeconds(number.bigDecimalValue().movePointLeft(3));
                } else if (pointInTime && style == DateStyle.EPOCH_SECONDS) {
                    instant = JsonDates.fromSeconds(number.bigDecimalValue());
                } else if (pointInTime && config.lenientDates) {
                    instant = JsonDates.fromEpoch(number.bigDecimalValue());
                } else {
                    throw new JsonException("expected a date string but found number");
                }
                return fromInstant(instant, target, zone(format, config));
            }
            String text = json.asString();
            if (text.length() > MAX_LENGTH) {
                throw new JsonException("date text is too long");
            }
            if (format != null && !format.pattern().isEmpty()) {
                return fromPattern(formatter(format).parse(text), target, zone(format, config));
            }
            return config.lenientDates ? lenient(text, target, config.zone) : strict(text, target);
        } catch (DateTimeException | ArithmeticException | IllegalArgumentException e) {
            // JDK messages repeat the input, so only the type is reported.
            throw new JsonException("invalid " + target.getSimpleName() + " value");
        }
    }

    private static Object lenient(String text, Class<?> target, ZoneId zone) {
        if (target == LocalDate.class) {
            return JsonDates.parseLocalDate(text);
        }
        if (target == LocalDateTime.class) {
            return JsonDates.parseLocalDateTime(text);
        }
        if (target == Instant.class) {
            return JsonDates.parseInstant(text, zone);
        }
        if (target == OffsetDateTime.class) {
            return JsonDates.parseOffsetDateTime(text, zone);
        }
        if (target == ZonedDateTime.class) {
            return JsonDates.parseZonedDateTime(text, zone);
        }
        if (target.getName().equals("java.sql.Date")) {
            return SqlDates.fromLocalDate(JsonDates.parseLocalDate(text));
        }
        if (Calendar.class.isAssignableFrom(target) || Date.class.isAssignableFrom(target)
                && !target.getName().equals("java.sql.Time")) {
            ZonedDateTime zoned = JsonDates.parseZonedDateTime(text, zone);
            return Calendar.class.isAssignableFrom(target) ? calendar(zoned, target)
                    : fromInstant(zoned.toInstant(), target, zone);
        }
        return strict(text, target);
    }

    private static Object strict(String text, Class<?> target) {
        if (target == Instant.class) {
            return Instant.parse(text);
        }
        if (target == LocalDate.class) {
            return LocalDate.parse(text);
        }
        if (target == LocalDateTime.class) {
            return LocalDateTime.parse(text);
        }
        if (target == LocalTime.class) {
            return LocalTime.parse(text);
        }
        if (target == OffsetDateTime.class) {
            return OffsetDateTime.parse(text);
        }
        if (target == OffsetTime.class) {
            return OffsetTime.parse(text);
        }
        if (target == ZonedDateTime.class) {
            return ZonedDateTime.parse(text);
        }
        if (target == Year.class) {
            return Year.parse(text);
        }
        if (target == YearMonth.class) {
            return YearMonth.parse(text);
        }
        if (target == MonthDay.class) {
            return MonthDay.parse(text);
        }
        if (target == Duration.class) {
            return Duration.parse(text);
        }
        if (target == Period.class) {
            return Period.parse(text);
        }
        if (target.getName().equals("java.sql.Date")) {
            return SqlDates.fromLocalDate(LocalDate.parse(text));
        }
        if (target.getName().equals("java.sql.Time")) {
            return SqlDates.fromLocalTime(LocalTime.parse(text));
        }
        if (Calendar.class.isAssignableFrom(target)) {
            return calendar(ZonedDateTime.parse(text), target);
        }
        return fromInstant(Instant.parse(text), target, ZoneId.of("Z"));
    }

    private static Object fromPattern(TemporalAccessor parsed, Class<?> target, ZoneId fallback) {
        if (target == LocalDate.class) {
            return LocalDate.from(parsed);
        }
        if (target == LocalDateTime.class) {
            return LocalDateTime.from(parsed);
        }
        if (target == LocalTime.class) {
            return LocalTime.from(parsed);
        }
        if (target == Year.class) {
            return Year.from(parsed);
        }
        if (target == YearMonth.class) {
            return YearMonth.from(parsed);
        }
        if (target == MonthDay.class) {
            return MonthDay.from(parsed);
        }
        if (target == OffsetTime.class) {
            return OffsetTime.from(parsed);
        }
        if (target.getName().equals("java.sql.Date")) {
            return SqlDates.fromLocalDate(LocalDate.from(parsed));
        }
        if (target.getName().equals("java.sql.Time")) {
            return SqlDates.fromLocalTime(LocalTime.from(parsed));
        }
        ZoneId zone = parsed.query(TemporalQueries.zone());
        LocalDate date = LocalDate.from(parsed);
        LocalTime time = parsed.query(TemporalQueries.localTime());
        LocalDateTime local = LocalDateTime.of(date, time == null ? LocalTime.MIDNIGHT : time);
        ZonedDateTime zoned = local.atZone(zone != null ? zone : fallback);
        if (target == ZonedDateTime.class) {
            return zoned;
        }
        if (target == OffsetDateTime.class) {
            return zoned.toOffsetDateTime();
        }
        if (Calendar.class.isAssignableFrom(target)) {
            return calendar(zoned, target);
        }
        return fromInstant(zoned.toInstant(), target, zoned.getZone());
    }

    private static Calendar calendar(ZonedDateTime zoned, Class<?> target) {
        if (!target.isAssignableFrom(GregorianCalendar.class)) {
            throw new JsonException("unsupported calendar type " + target.getName());
        }
        GregorianCalendar calendar = GregorianCalendar.from(zoned);
        calendar.setTimeZone(TimeZone.getTimeZone(zoned.getZone()));
        return calendar;
    }

    private static Object fromInstant(Instant instant, Class<?> target, ZoneId zone) {
        if (target == Instant.class) {
            return instant;
        }
        if (target == OffsetDateTime.class) {
            return instant.atZone(zone).toOffsetDateTime();
        }
        if (target == ZonedDateTime.class) {
            return instant.atZone(zone);
        }
        if (Calendar.class.isAssignableFrom(target)) {
            return calendar(instant.atZone(zone), target);
        }
        if (target == Date.class) {
            return new Date(instant.toEpochMilli());
        }
        if (target.getName().equals("java.sql.Timestamp")) {
            return SqlDates.fromInstant(instant);
        }
        throw new JsonException("unsupported date type " + target.getName());
    }
}
