package com.turing.md.client;

import com.turing.md.common.CcyPair;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.calendar.ValueDateCalculator;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InstrumentResolverTest {

    private static final int EURUSD = CcyPair.parse("EURUSD");
    private static final int GBPUSD = CcyPair.parse("GBPUSD");
    private final ValueDateCalculator dates = new ValueDateCalculator(HolidayCalendars.bundled());

    static long ny(String local) {
        var z = LocalDateTime.parse(local).atZone(TradeDateClock.NEW_YORK).toInstant();
        return z.getEpochSecond() * 1_000_000_000L + z.getNano();
    }

    private InstrumentResolver resolver(InstrumentSelector... s) {
        InstrumentResolver r = new InstrumentResolver(List.of(s), dates, new TradeDateClock(), TenorSet.parse("SN,1W,1M"));
        r.onTime(ny("2026-12-02T10:00:00"));
        return r;
    }

    @Test
    void spotAndOutrightByTenor() {
        InstrumentResolver r = resolver(InstrumentSelector.spot("EURUSD"), InstrumentSelector.outright("EURUSD", "M1"));
        int oneM = dates.valueDate(EURUSD, 20261202, Tenor.parse("1M"));
        assertTrue(r.wants(InstrumentKey.spot(EURUSD, 20261204)));
        assertTrue(r.wants(InstrumentKey.outright(EURUSD, oneM)));
        assertFalse(r.wants(InstrumentKey.outright(EURUSD, 20261211)), "1W wasn't asked for");
        assertFalse(r.wants(InstrumentKey.spot(GBPUSD, 20261204)));
        assertEquals("1M", r.label(InstrumentKey.outright(EURUSD, oneM)));
        assertEquals("1W", r.label(InstrumentKey.outright(EURUSD, 20261211)), "labels come from the label tenors too");
        assertEquals("2026-12-15", r.label(InstrumentKey.outright(EURUSD, 20261215)));
        assertEquals("SP", r.label(InstrumentKey.spot(EURUSD, 20261204)));
    }

    @Test
    void allOfAndAny() {
        InstrumentResolver r = resolver(InstrumentSelector.allOf("GBPUSD"));
        assertTrue(r.wants(InstrumentKey.outright(GBPUSD, 20270115)));
        assertFalse(r.wants(InstrumentKey.spot(EURUSD, 20261204)));
        assertTrue(resolver(InstrumentSelector.any()).wants(InstrumentKey.spot(EURUSD, 20261204)));
    }

    @Test
    void rollMovesTheTenorToItsNewDate() {
        InstrumentResolver r = resolver(InstrumentSelector.outright("EURUSD", "1W"));
        assertTrue(r.wants(InstrumentKey.outright(EURUSD, 20261211)));
        assertFalse(r.onTime(ny("2026-12-02T16:59:59")));
        assertTrue(r.onTime(ny("2026-12-02T17:00:01")));
        assertEquals(20261203, r.tradeDate());
        int newWeek = dates.valueDate(EURUSD, 20261203, Tenor.parse("1W"));
        assertTrue(r.wants(InstrumentKey.outright(EURUSD, newWeek)));
        assertFalse(r.wants(InstrumentKey.outright(EURUSD, 20261211)) && newWeek != 20261211);
        assertEquals(1, r.rolls());
    }

    @Test
    void selectorsValidate() {
        assertThrows(IllegalArgumentException.class, () -> InstrumentSelector.outright("EURUSD", "SP"));
        assertThrows(IllegalArgumentException.class, () -> InstrumentSelector.outright("EURUSD", "B"));
        assertEquals(EURUSD, InstrumentSelector.outright("EURUSD", "1M").pair());
        assertEquals(0, InstrumentSelector.any().pair());
    }
}
