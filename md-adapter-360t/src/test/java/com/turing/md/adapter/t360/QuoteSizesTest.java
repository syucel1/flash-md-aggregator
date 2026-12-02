package com.turing.md.adapter.t360;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QuoteSizesTest {

    @Test
    void humanUnitsSortedAndDeduplicated() {
        QuoteSizes q = QuoteSizes.parse("10m, 1m, 2.5M, 500k, 1000000, 1b");
        assertEquals(5, q.count());
        assertEquals(500_000, q.size(0));
        assertEquals(1_000_000, q.size(1));
        assertEquals(2_500_000, q.size(2));
        assertEquals(1_000_000_000L, q.max());
        assertEquals("500k,1m,2.5m,10m,1000m", q.format());
    }

    @Test
    void emptyAndRubbish() {
        assertTrue(QuoteSizes.parse("").isEmpty());
        assertTrue(QuoteSizes.parse(null).isEmpty());
        assertEquals(0, QuoteSizes.parse(" , ").max());
        assertThrows(IllegalArgumentException.class, () -> QuoteSizes.parse("lots"));
        assertThrows(IllegalArgumentException.class, () -> QuoteSizes.parse("0.5"));
        assertThrows(IllegalArgumentException.class, () -> QuoteSizes.parse("-1m"));
    }

    @Test
    void humanFormatting() {
        assertEquals("250", QuoteSizes.human(250));
        assertEquals("250k", QuoteSizes.human(250_000));
        assertEquals("1.25m", QuoteSizes.human(1_250_000));
        assertEquals("1.5m", QuoteSizes.human(1_500_000));
    }
}
