package com.turing.md.gateway.market;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TenorSet;
import org.junit.jupiter.api.Test;

import static com.turing.md.gateway.market.MarketBooks.EURUSD;
import static com.turing.md.gateway.market.MarketBooks.TS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstrumentIndexTest {

    private static final long DAY = 86_400_000_000_000L;

    private final InstrumentIndex idx = new InstrumentIndex(HolidayCalendars.bundled(), TenorSet.DEFAULT);

    @Test
    void resolvesSpotAndTenorsToTheBooksOnTheirDates() {
        long spot = InstrumentKey.spot(EURUSD, 20261204);
        assertFalse(idx.onBook(spot, TS));
        assertEquals(20261202, idx.tradeDate());
        int oneM = idx.valueDate(EURUSD, TenorCodes.parse("1M"));
        long fwd = InstrumentKey.outright(EURUSD, oneM);
        assertEquals(InstrumentKey.NONE, idx.resolve(EURUSD, "1M"), "no book yet");
        idx.onBook(fwd, TS);

        assertEquals(spot, idx.resolve(EURUSD, "SP"));
        assertEquals(spot, idx.resolve(EURUSD, "spot"));
        assertEquals(fwd, idx.resolve(EURUSD, "1M"));
        assertEquals(fwd, idx.resolve(EURUSD, "M1"), "FIX style code");
        assertEquals("SP", idx.label(spot));
        assertEquals("1M", idx.label(fwd));
        assertEquals("2026-12-23", idx.label(InstrumentKey.outright(EURUSD, 20261223)), "broken date");
        assertEquals(2, idx.bookCount());
        assertTrue(idx.hasPair(EURUSD));
        assertThrows(IllegalArgumentException.class, () -> idx.resolve(EURUSD, "7Q"));
    }

    @Test
    void spotFollowsTheLatestValueDate() {
        idx.onBook(InstrumentKey.spot(EURUSD, 20261207), TS);
        idx.onBook(InstrumentKey.spot(EURUSD, 20261204), TS);
        assertEquals(InstrumentKey.spot(EURUSD, 20261207), idx.spot(EURUSD));
    }

    @Test
    void rollForgetsOutrightsThatAreNowInThePast() {
        idx.onBook(InstrumentKey.spot(EURUSD, 20261204), TS);
        idx.onBook(InstrumentKey.outright(EURUSD, 20261203), TS);
        idx.onBook(InstrumentKey.outright(EURUSD, 20261211), TS);
        String before = idx.ladder(EURUSD).labelOf(20261211);
        assertEquals("1W", before);

        // next evening after 17:00 New York, trade date moves to the 3rd... then the 4th
        assertTrue(idx.onBook(InstrumentKey.spot(EURUSD, 20261207), TS + DAY));
        assertEquals(20261203, idx.tradeDate());
        assertTrue(idx.onBook(InstrumentKey.spot(EURUSD, 20261208), TS + 2 * DAY));
        assertEquals(20261204, idx.tradeDate());
        assertFalse(idx.outrights(EURUSD).containsKey(20261203));
        assertTrue(idx.outrights(EURUSD).containsKey(20261211));
        assertEquals("2026-12-11", idx.label(InstrumentKey.outright(EURUSD, 20261211)), "ladder rebuilt, no longer 1W");
    }

    @Test
    void wallClockWhenNoMessageCameYet() {
        assertTrue(idx.tradeDate() > 20260101);
    }
}
