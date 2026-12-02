package com.turing.md.common.forward;

import com.turing.md.common.Prices;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutrightMathTest {

    @Test
    void outrightAndBack() {
        assertEquals(1_086_185, OutrightMath.outright(1_084_950, 1_235));
        assertEquals(1_235, OutrightMath.points(1_086_185, 1_084_950));
        assertEquals(Prices.NULL, OutrightMath.outright(Prices.NULL, 5));
        assertEquals(Prices.NULL, OutrightMath.points(5, Prices.NULL));
        assertThrows(ArithmeticException.class, () -> OutrightMath.outright(Long.MAX_VALUE, 1));
    }

    @Test
    void outrightSpreadIsSpotSpreadPlusPointsSpread() {
        // spot 1.084950 / 1.085000, points 12.30 / 12.50 -> outright 1.086180 / 1.086250, 70 units wide
        assertEquals(70, OutrightMath.outrightSpread(1_084_950, 1_085_000, 1_230, 1_250));
        assertEquals(1_240, OutrightMath.midPoints(1_230, 1_250));
        assertEquals(-4, OutrightMath.midPoints(-10, 1), "-4.5 toward zero");
    }

    @Test
    void interpolationRounding() {
        assertEquals(50, OutrightMath.interpolate(0, 0, 10, 100, 5));
        assertEquals(33, OutrightMath.interpolate(0, 0, 3, 100, 1));
        assertEquals(67, OutrightMath.interpolate(0, 0, 3, 100, 2));
        assertEquals(-67, OutrightMath.interpolate(0, 0, 3, -100, 2));
        assertEquals(5, OutrightMath.interpolate(0, 0, 2, 10, 1));
        assertEquals(-5, OutrightMath.interpolate(0, 0, 2, -10, 1));
        assertEquals(7, OutrightMath.interpolate(4, 7, 4, 9, 4));
        assertEquals(150, OutrightMath.interpolate(0, 0, 10, 100, 15), "extrapolates if asked, the curve doesn't ask");
    }
}
