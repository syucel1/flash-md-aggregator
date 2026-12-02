package com.turing.md.common.calendar;

import com.turing.md.common.Dates;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * FX trade date: rolls at 17:00 New York, and the Friday 17:00 roll goes straight to Monday.
 *
 * <p>{@link #tradeDate(long)} allocates (java.time), so callers use {@link #nextRollNanos(long)} to
 * know when they next need to look, and otherwise compare a long. That's what
 * {@link TradeDateTracker} does.
 */
public final class TradeDateClock {

    public static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    public static final LocalTime ROLL_TIME = LocalTime.of(17, 0);

    private final ZoneId zone;
    private final LocalTime rollTime;

    public TradeDateClock() {
        this(NEW_YORK, ROLL_TIME);
    }

    public TradeDateClock(ZoneId zone, LocalTime rollTime) {
        this.zone = zone;
        this.rollTime = rollTime;
    }

    /** Trade date (yyyymmdd) in force at {@code epochNanos}. */
    public int tradeDate(long epochNanos) {
        ZonedDateTime local = toZoned(epochNanos);
        LocalDate d = local.toLocalDate();
        if (!local.toLocalTime().isBefore(rollTime)) {
            d = d.plusDays(1);
        }
        return Dates.from(skipWeekend(d));
    }

    /** Epoch nanos of the first roll strictly after {@code epochNanos}. */
    public long nextRollNanos(long epochNanos) {
        ZonedDateTime local = toZoned(epochNanos);
        ZonedDateTime roll = local.toLocalDate().atTime(rollTime).atZone(zone);
        if (!roll.isAfter(local)) {
            roll = roll.plusDays(1);
        }
        // a roll only "happens" on days when the trade date actually changes; skip Sat/Sun 17:00
        while (roll.getDayOfWeek() == DayOfWeek.SATURDAY) {
            roll = roll.plusDays(1);
        }
        Instant i = roll.toInstant();
        return i.getEpochSecond() * 1_000_000_000L + i.getNano();
    }

    private ZonedDateTime toZoned(long epochNanos) {
        return Instant.ofEpochSecond(Math.floorDiv(epochNanos, 1_000_000_000L), Math.floorMod(epochNanos, 1_000_000_000L)).atZone(zone);
    }

    private static LocalDate skipWeekend(LocalDate d) {
        if (d.getDayOfWeek() == DayOfWeek.SATURDAY) {
            return d.plusDays(2);
        }
        if (d.getDayOfWeek() == DayOfWeek.SUNDAY) {
            return d.plusDays(1);
        }
        return d;
    }
}
