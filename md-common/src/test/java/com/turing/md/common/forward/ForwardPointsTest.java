package com.turing.md.common.forward;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Prices;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForwardPointsTest {

    private final int eurusd = CcyPair.parse("EURUSD");
    private final int usdjpy = CcyPair.parse("USDJPY");

    @Test
    void pipSizes() {
        assertEquals(4, ForwardPoints.pipDecimals(eurusd));
        assertEquals(2, ForwardPoints.pipDecimals(usdjpy));
        assertEquals(100, ForwardPoints.pipUnits(eurusd, 6));
        assertEquals(100, ForwardPoints.pipUnits(usdjpy, 4));
        assertThrows(IllegalArgumentException.class, () -> ForwardPoints.pipUnits(eurusd, 3));
    }

    @Test
    void venuePipsToScaledPoints() {
        // EURUSD 1M +12.35 pips = 0.001235 -> 1235 at scale 6
        assertEquals(1235, ForwardPoints.fromPips(1235, -2, eurusd, 6));
        assertEquals(-40, ForwardPoints.fromPips(-4, -1, eurusd, 6));
        // USDJPY -45.5 pips = -0.455 -> -4550 at scale 4
        assertEquals(-4550, ForwardPoints.fromPips(-455, -1, usdjpy, 4));
        // finer than the scale: half even
        assertEquals(1234, ForwardPoints.fromPips(123425, -4, eurusd, 6));
    }

    @Test
    void displayInPips() {
        assertEquals("+12.4", ForwardPoints.format(1235, eurusd, 6));
        assertEquals("-0.4", ForwardPoints.format(-40, eurusd, 6));
        assertEquals("0.0", ForwardPoints.format(0, eurusd, 6));
        assertEquals("-45.5", ForwardPoints.format(-4550, usdjpy, 4));
        assertEquals("-", ForwardPoints.format(Prices.NULL, eurusd, 6));
        assertEquals(12.35, ForwardPoints.toPips(1235, eurusd, 6), 1e-12);
        assertTrue(Double.isNaN(ForwardPoints.toPips(Prices.NULL, eurusd, 6)));
    }
}
