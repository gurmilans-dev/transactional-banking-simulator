package io.github.gurmilansdev.bankingsim.platform.time;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;

/**
 * The calendar the bank's customers live by. Instants are stored and exchanged in UTC; a "day" or a
 * "month" in a filter or in a report is always the Italian one (domain model §5), so 23:30 UTC on
 * 31 October already belongs to November.
 */
public final class BusinessCalendar {

    public static final ZoneId ZONE = ZoneId.of("Europe/Rome");

    private BusinessCalendar() {
    }

    /** The first instant of a day; with daylight saving, a day lasts 23, 24 or 25 hours. */
    public static Instant startOfDay(LocalDate day) {
        return day.atStartOfDay(ZONE).toInstant();
    }

    /** The first instant after a day: the exclusive end of a range that includes the whole day. */
    public static Instant endOfDay(LocalDate day) {
        return startOfDay(day.plusDays(1));
    }

    /** The day an instant falls on in Italy: 23:30 UTC on 31 October is 1 November. */
    public static LocalDate dayOf(Instant instant) {
        return instant.atZone(ZONE).toLocalDate();
    }

    /** The calendar month an instant falls in, in Italy. */
    public static YearMonth monthOf(Instant instant) {
        return YearMonth.from(instant.atZone(ZONE));
    }
}
