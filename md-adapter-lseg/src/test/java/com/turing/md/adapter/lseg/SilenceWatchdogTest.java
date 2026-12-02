package com.turing.md.adapter.lseg;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SilenceWatchdogTest {

    private static final long S = 1_000_000_000L;

    private static SilenceWatchdog dog() {
        SilenceWatchdog w = new SilenceWatchdog(5 * S, 3 * S, Map.of("USD/TRY", 30 * S), 0);
        w.watch("EUR/USD", 0);
        w.watch("GBP/USD", 0);
        w.watch("USD/TRY", 0);
        return w;
    }

    @Test
    void quietSymbolIsReportedOnceAndRearmedByItsNextUpdate() {
        SilenceWatchdog w = dog();
        for (long t = 0; t <= 6 * S; t += S / 2) {
            w.onUpdate("EUR/USD", t);
        }
        SilenceWatchdog.Check c = w.check(6 * S);
        assertEquals(List.of("GBP/USD"), c.silentSymbols());
        assertFalse(c.venueSilent());
        assertTrue(w.check(7 * S).silentSymbols().isEmpty(), "reported once");

        w.onUpdate("GBP/USD", 7 * S);
        w.onUpdate("EUR/USD", 11 * S);
        assertTrue(w.check(11 * S).silentSymbols().isEmpty());
        assertEquals(List.of("GBP/USD"), w.check(12 * S).silentSymbols());
    }

    @Test
    void thinPairsUseTheirOwnThreshold() {
        SilenceWatchdog w = dog();
        for (long t = 0; t <= 31 * S; t += S) {
            w.onUpdate("EUR/USD", t);
            w.onUpdate("GBP/USD", t);
            SilenceWatchdog.Check c = w.check(t);
            if (t < 30 * S) {
                assertTrue(c.isEmpty(), "at " + t);
            } else if (t == 30 * S) {
                assertEquals(List.of("USD/TRY"), c.silentSymbols());
            }
        }
    }

    @Test
    void venueWideSilenceIsOneReportNotOnePerSymbol() {
        SilenceWatchdog w = dog();
        SilenceWatchdog.Check c = w.check(3 * S);
        assertTrue(c.venueSilent());
        assertEquals(3 * S, c.venueQuietNanos());
        assertTrue(c.silentSymbols().isEmpty());
        assertTrue(w.check(10 * S).isEmpty(), "symbols were covered by the venue report");

        w.onUpdate("EUR/USD", 11 * S);
        assertTrue(w.check(11 * S).isEmpty());
        assertTrue(w.check(14 * S).venueSilent(), "re-armed by any update");
    }

    @Test
    void rearmAfterLogon() {
        SilenceWatchdog w = dog();
        assertTrue(w.check(4 * S).venueSilent());
        w.rearmAll(100 * S);
        assertTrue(w.check(102 * S).isEmpty());
        assertTrue(w.check(103 * S).venueSilent());
    }

    @Test
    void unwatchedSymbolsDontCountAndEmptyWatchIsNeverSilent() {
        SilenceWatchdog w = new SilenceWatchdog(S, S, Map.of(), 0);
        assertTrue(w.check(100 * S).isEmpty());
        w.watch("EUR/USD", 0);
        w.unwatch("EUR/USD");
        assertTrue(w.check(100 * S).isEmpty());
        assertEquals(0, w.watched());
    }
}
