package com.turing.md.engine.view;

import com.turing.md.common.CcyPair;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SizeBandsTest {

    @Test
    void perPairWithFallback() {
        SizeBands b = new SizeBands().fallback(5_000_000, 1_000_000).pair(CcyPair.parse("EURUSD"), 10, 1, 10);
        assertArrayEquals(new long[] {1, 10}, b.forPair(CcyPair.parse("EURUSD")));
        assertArrayEquals(new long[] {1_000_000, 5_000_000}, b.forPair(CcyPair.parse("USDJPY")));
        assertTrue(b.any());
        assertFalse(new SizeBands().any());
        assertArrayEquals(new long[0], new SizeBands().forPair(CcyPair.parse("EURUSD")));
    }

    @Test
    void invalid() {
        assertThrows(IllegalArgumentException.class, () -> new SizeBands().fallback(0));
        assertThrows(IllegalArgumentException.class, () -> new SizeBands().fallback(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14,
                15, 16, 17));
    }
}
