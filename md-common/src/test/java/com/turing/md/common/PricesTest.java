package com.turing.md.common;

import com.turing.md.testsupport.AllocationGate;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PricesTest {

    @Test
    void parsesPlainDecimals() {
        assertEquals(1_053_125L, Prices.parse("1.053125", 6));
        assertEquals(1_053_120L, Prices.parse("1.05312", 6));
        assertEquals(1_510_000L, Prices.parse("151", 4));
        assertEquals(1_512_340L, Prices.parse("151.234", 4));
        assertEquals(-450L, Prices.parse("-0.00045", 6));
        assertEquals(450L, Prices.parse("+0.00045", 6));
        assertEquals(0L, Prices.parse("0", 6));
        assertEquals(0L, Prices.parse("0.000", 6));
    }

    @Test
    void roundsHalfEvenByDefault() {
        assertEquals(1_053_12L, Prices.parse("1.053125", 5));   // 5 -> even (2)
        assertEquals(1_053_14L, Prices.parse("1.053135", 5));   // 5 -> even (4)
        assertEquals(1_053_13L, Prices.parse("1.0531251", 5));  // > half -> up
    }

    @Test
    void divideMatchesBigDecimalForAllModesWeUse() {
        RoundingMode[] modes = {RoundingMode.DOWN, RoundingMode.UP, RoundingMode.FLOOR, RoundingMode.CEILING,
            RoundingMode.HALF_UP, RoundingMode.HALF_DOWN, RoundingMode.HALF_EVEN};
        Random rnd = new Random(42);
        for (int i = 0; i < 20_000; i++) {
            long v = rnd.nextLong() % 10_000_000_000L;
            long d = 1 + rnd.nextInt(10_000);
            if (rnd.nextBoolean()) {
                d = -d;
            }
            for (RoundingMode m : modes) {
                long expected = BigDecimal.valueOf(v).divide(BigDecimal.valueOf(d), 0, m).longValueExact();
                assertEquals(expected, Prices.divide(v, d, m), v + "/" + d + " " + m);
            }
        }
    }

    @Test
    void fromDecimalScalesUpAndDown() {
        assertEquals(1_053_120L, Prices.fromDecimal(105_312, -5, 6, RoundingMode.HALF_EVEN));
        assertEquals(105_31L, Prices.fromDecimal(1_053_125, -6, 4, RoundingMode.DOWN));
        assertEquals(15_100_000L, Prices.fromDecimal(151, 0, 5, RoundingMode.HALF_EVEN));
        assertThrows(ArithmeticException.class, () -> Prices.fromDecimal(Long.MAX_VALUE / 10, 0, 6, RoundingMode.HALF_EVEN));
    }

    @Test
    void formatsWithFixedDecimals() {
        assertEquals("1.053125", Prices.toString(1_053_125L, 6));
        assertEquals("151.2340", Prices.toString(1_512_340L, 4));
        assertEquals("-0.000450", Prices.toString(-450L, 6));
        assertEquals("0.000001", Prices.toString(1L, 6));
        assertEquals("12", Prices.toString(12L, 0));
        assertEquals("null", Prices.toString(Prices.NULL, 6));
    }

    @Test
    void parseFormatRoundTripRandomised() {
        Random rnd = new Random(7);
        for (int i = 0; i < 50_000; i++) {
            int scale = rnd.nextInt(8);
            long p = rnd.nextLong() % 1_000_000_000_000L;
            assertEquals(p, Prices.parse(Prices.toString(p, scale), scale));
        }
    }

    @Test
    void rejectsJunk() {
        assertThrows(NumberFormatException.class, () -> Prices.parse("", 6));
        assertThrows(NumberFormatException.class, () -> Prices.parse("1.2.3", 6));
        assertThrows(NumberFormatException.class, () -> Prices.parse("1,05", 6));
        assertThrows(NumberFormatException.class, () -> Prices.parse("1e5", 6));
    }

    @Test
    void midRoundsHalfEven() {
        assertEquals(1_053_125L, Prices.mid(1_053_120L, 1_053_130L));
        assertEquals(1_053_122L, Prices.mid(1_053_120L, 1_053_125L)); // 1053122.5 -> even
    }

    @Test
    void parseDoesNotAllocate() {
        String s = "1.053125";
        long[] sink = new long[1];
        AllocationGate.assertAllocationFree("Prices.parse", () -> sink[0] += Prices.parse(s, 6));
    }
}
