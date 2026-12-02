package com.turing.md.common.calendar;

import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TradeDateClockTest {

    private final TradeDateClock clock = new TradeDateClock();

    private static long ny(String localDateTime) {
        ZonedDateTime z = java.time.LocalDateTime.parse(localDateTime).atZone(TradeDateClock.NEW_YORK);
        return z.toInstant().getEpochSecond() * 1_000_000_000L + z.toInstant().getNano();
    }

    @Test
    void rollsAtFivePmNewYork() {
        assertEquals(20261202, clock.tradeDate(ny("2026-12-02T16:59:59.999")));
        assertEquals(20261203, clock.tradeDate(ny("2026-12-02T17:00:00")));
    }

    @Test
    void fridayRollGoesToMonday() {
        assertEquals(20261204, clock.tradeDate(ny("2026-12-04T16:59")));
        assertEquals(20261207, clock.tradeDate(ny("2026-12-04T17:00")));
        assertEquals(20261207, clock.tradeDate(ny("2026-12-05T12:00")));
        assertEquals(20261207, clock.tradeDate(ny("2026-12-06T16:00")));
        assertEquals(20261208, clock.tradeDate(ny("2026-12-07T17:00")));
    }

    @Test
    void summerTimeIsHandledByTheZoneNotByUs() {
        // EDT: 17:00 NY = 21:00 UTC
        assertEquals(20260716, clock.tradeDate(ny("2026-07-15T17:00")));
        assertEquals(20260715, clock.tradeDate(ny("2026-07-15T16:59")));
    }

    @Test
    void nextRollSkipsTheWeekend() {
        assertEquals(ny("2026-12-02T17:00"), clock.nextRollNanos(ny("2026-12-02T09:00")));
        assertEquals(ny("2026-12-03T17:00"), clock.nextRollNanos(ny("2026-12-02T17:00")));
        // after Friday's roll the clock's next check is Sunday 17:00. The trade date is already Monday
        // by then so nothing changes; the tracker only reports a roll when the date actually moves.
        long next = clock.nextRollNanos(ny("2026-12-04T17:30"));
        assertEquals(ny("2026-12-06T17:00"), next);
    }

    @Test
    void trackerReportsRollsOnce() {
        TradeDateTracker t = new TradeDateTracker(clock);
        assertEquals(0, t.onTime(ny("2026-12-02T10:00")));
        assertEquals(20261202, t.tradeDate());
        assertEquals(0, t.onTime(ny("2026-12-02T16:00")));
        assertEquals(20261202, t.onTime(ny("2026-12-02T17:00:00.001")));
        assertEquals(20261203, t.tradeDate());
        assertEquals(0, t.onTime(ny("2026-12-02T18:00")));
        // Friday roll, then the Sunday 17:00 check that changes nothing
        assertEquals(20261203, t.onTime(ny("2026-12-03T17:01")));
        assertEquals(20261204, t.onTime(ny("2026-12-04T17:01")));
        assertEquals(20261207, t.tradeDate());
        assertEquals(0, t.onTime(ny("2026-12-06T17:05")));
        assertEquals(20261207, t.tradeDate());
    }
}
