package com.turing.md.common;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatesTest {

    @Test
    void epochDayMatchesJavaTimeOverAWideRange() {
        LocalDate d = LocalDate.of(1990, 1, 1);
        LocalDate end = LocalDate.of(2100, 12, 31);
        while (!d.isAfter(end)) {
            int ymd = Dates.from(d);
            assertEquals(d.toEpochDay(), Dates.toEpochDay(ymd), "epochDay " + d);
            assertEquals(ymd, Dates.fromEpochDay(d.toEpochDay()), "fromEpochDay " + d);
            assertEquals(d.getDayOfWeek().getValue(), Dates.dayOfWeek(ymd), "dow " + d);
            d = d.plusDays(1);
        }
    }

    @Test
    void addMonthsClampsLikeJavaTime() {
        int[] starts = {20260131, 20260228, 20260330, 20240229, 20261130, 20261231};
        for (int s : starts) {
            for (int m = -24; m <= 24; m++) {
                LocalDate expected = Dates.toLocalDate(s).plusMonths(m);
                assertEquals(Dates.from(expected), Dates.addMonths(s, m), s + " + " + m + "M");
            }
        }
    }

    @Test
    void weekends() {
        assertTrue(Dates.isWeekend(20261205));   // Saturday
        assertTrue(Dates.isWeekend(20261206));   // Sunday
        assertFalse(Dates.isWeekend(20261207));  // Monday
    }

    @Test
    void parseAndFormat() {
        assertEquals(20261204, Dates.parse("2026-12-04"));
        assertEquals(20261204, Dates.parse("20261204"));
        assertEquals("2026-12-04", Dates.toIsoString(20261204));
        assertEquals("2027-01-09", Dates.toIsoString(20270109));
        assertThrows(IllegalArgumentException.class, () -> Dates.parse("2026-02-30"));
        assertThrows(IllegalArgumentException.class, () -> Dates.parse("2026/12/04"));
    }

    @Test
    void monthEnds() {
        assertEquals(20240229, Dates.lastDayOfMonth(20240210));
        assertEquals(20260228, Dates.lastDayOfMonth(20260201));
        assertEquals(20261130, Dates.lastDayOfMonth(20261101));
        assertEquals(31, Dates.daysBetween(20261201, 20270101));
    }
}
