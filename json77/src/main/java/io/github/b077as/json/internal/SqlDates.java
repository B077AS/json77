package io.github.b077as.json.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

/** Kept apart so that the java.sql module is only needed by applications that use these types. */
final class SqlDates {

    private SqlDates() {
    }

    static Object toTemporal(java.util.Date value) {
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate();
        }
        if (value instanceof java.sql.Time time) {
            return time.toLocalTime();
        }
        return ((java.sql.Timestamp) value).toInstant();
    }

    static Object fromLocalDate(LocalDate date) {
        return java.sql.Date.valueOf(date);
    }

    static Object fromLocalTime(LocalTime time) {
        return java.sql.Time.valueOf(time);
    }

    static Object fromInstant(Instant instant) {
        return java.sql.Timestamp.from(instant);
    }
}
