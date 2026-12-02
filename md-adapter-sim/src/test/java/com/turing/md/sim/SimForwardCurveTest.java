package com.turing.md.sim;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimForwardCurveTest {

    private final SimForwardCurve c = SimForwardCurve.defaults();

    @Test
    void pointsGrowWithTheTenorAndSoDoesTheSpread() {
        SimForwardCurve.Points w = c.points("EUR/USD", 7);
        SimForwardCurve.Points m = c.points("EUR/USD", 31);
        SimForwardCurve.Points y = c.points("EUR/USD", 365);
        assertTrue(w.midTicks() < m.midTicks() && m.midTicks() < y.midTicks());
        assertEquals(1_500, y.midTicks());
        assertTrue(y.askTicks() - y.bidTicks() > w.askTicks() - w.bidTicks());
        assertTrue(w.bidTicks() < w.askTicks());
    }

    @Test
    void discountPairsAndPreSpot() {
        assertTrue(c.points("USD/JPY", 90).midTicks() < 0);
        assertTrue(c.points("EUR/USD", -1).midTicks() <= 0, "TN goes the other way");
        assertEquals(0, c.points("EUR/USD", 0).midTicks());
    }

    @Test
    void deterministicAndStrict() {
        assertEquals(c.points("GBP/USD", 63), SimForwardCurve.defaults().points("GBP/USD", 63));
        assertThrows(IllegalArgumentException.class, () -> c.points("AUD/USD", 30));
        assertTrue(c.knows("USD/JPY"));
    }
}
