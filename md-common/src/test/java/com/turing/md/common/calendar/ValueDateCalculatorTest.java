package com.turing.md.common.calendar;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Currencies;
import com.turing.md.common.Dates;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ValueDateCalculatorTest {

    private final HolidayCalendars calendars = HolidayCalendars.bundled();
    private final ValueDateCalculator calc = new ValueDateCalculator(calendars);

    @Test
    void goldenFile() throws IOException {
        int cases = 0;
        try (InputStream is = getClass().getResourceAsStream("/value-dates.golden")) {
            assertNotNull(is);
            BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank() || line.startsWith("#")) {
                    continue;
                }
                String[] f = line.trim().split("\\s+", 5);
                int pair = CcyPair.parse(f[0]);
                int trade = Integer.parseInt(f[1]);
                Tenor tenor = Tenor.parse(f[2]);
                int expected = Integer.parseInt(f[3]);
                String why = f.length > 4 ? f[4] : "";
                assertEquals(expected, calc.valueDate(pair, trade, tenor), line + "  <- " + why);
                cases++;
            }
        }
        assertTrue(cases >= 20, "golden file has the cases we expect, got " + cases);
    }

    @Test
    void spotIsNeverAHolidayOfEitherCurrencyOrUsd() {
        int[] pairs = {CcyPair.parse("EURUSD"), CcyPair.parse("GBPUSD"), CcyPair.parse("EURGBP"), CcyPair.parse("USDCAD"),
            CcyPair.parse("EURCHF"), CcyPair.parse("USDCHF")};
        HolidayCalendar usd = calendars.get(Currencies.USD);
        for (int pair : pairs) {
            HolidayCalendar b = calendars.get(CcyPair.base(pair));
            HolidayCalendar q = calendars.get(CcyPair.quote(pair));
            for (int d = 20260102; d < 20271215; d = Dates.addDays(d, 1)) {
                if (Dates.isWeekend(d)) {
                    continue;
                }
                int spot = calc.spotDate(pair, d);
                String ctx = CcyPair.toString(pair) + " trade " + d + " spot " + spot;
                assertTrue(spot > d, ctx);
                assertTrue(b.isBusinessDay(spot) && q.isBusinessDay(spot) && usd.isBusinessDay(spot), ctx);
                assertTrue(Dates.daysBetween(d, spot) <= 8, ctx + " suspiciously far");
                // tenors are monotonic
                int prev = spot;
                for (String t : new String[] {"SN", "1W", "2W", "1M", "2M", "3M", "6M", "9M", "1Y"}) {
                    int vd = calc.valueDate(pair, d, Tenor.parse(t));
                    assertTrue(vd > prev, ctx + " " + t + "=" + vd + " not after " + prev);
                    prev = vd;
                }
            }
        }
    }

    @Test
    void unknownCurrencyFallsBackToWeekendsOnlyAndIsReported() {
        HolidayCalendars cals = HolidayCalendars.bundled();
        ValueDateCalculator c = new ValueDateCalculator(cals);
        assertEquals(20261204, c.spotDate(CcyPair.parse("USDJPY"), 20261202));
        assertTrue(cals.missing().contains("JPY"));
        assertFalse(cals.get(Currencies.JPY).isComplete());
    }

    @Test
    void brokenDateHasNoComputedValueDate() {
        assertThrows(IllegalArgumentException.class, () -> calc.valueDate(CcyPair.parse("EURUSD"), 20261202, Tenor.BROKEN));
    }
}
