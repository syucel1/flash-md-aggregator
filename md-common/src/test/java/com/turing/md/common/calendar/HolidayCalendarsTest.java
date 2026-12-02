package com.turing.md.common.calendar;

import com.turing.md.common.Currencies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HolidayCalendarsTest {

    @TempDir
    Path dir;

    @Test
    void bundledCalendarsLoad() {
        HolidayCalendars cals = HolidayCalendars.bundled();
        HolidayCalendar usd = cals.get(Currencies.USD);
        assertTrue(usd.isHoliday(20261126));
        assertFalse(usd.isBusinessDay(20261126));
        assertFalse(usd.isHoliday(20260703), "Fed does not observe Saturday holidays on Friday");
        assertTrue(usd.covers(2027));
        assertFalse(usd.covers(2028));
        assertTrue(cals.missing().isEmpty());
    }

    @Test
    void parsesCommentsBothDateFormatsAndCustomWeekend() throws IOException {
        String text = "# test\n\n2026-12-25  # xmas\n20261231\nweekend=FRI,SAT\n";
        HolidayCalendar c = HolidayCalendars.parse(Currencies.ILS, new StringReader(text));
        assertEquals(2, c.holidayCount());
        assertTrue(c.isHoliday(20261231));
        assertTrue(c.isWeekend(20261204));   // Friday
        assertFalse(c.isWeekend(20261206));  // Sunday is a working day with FRI,SAT
    }

    @Test
    void loadsFromDirectory() throws IOException {
        Files.writeString(dir.resolve("SEK.txt"), "2026-06-19\n2026-12-24\n");
        HolidayCalendars cals = HolidayCalendars.fromDirectory(dir);
        assertTrue(cals.get(Currencies.SEK).isHoliday(20261224));
    }

    @Test
    void badLineNamesTheFileLine() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> HolidayCalendars.parse(Currencies.SEK, new StringReader("2026-01-01\n2026-13-01\n")));
        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
    }
}
