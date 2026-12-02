package com.turing.md.common.calendar;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenorTest {

    @Test
    void parsesVenueSpellings() {
        assertSame(Tenor.ON, Tenor.parse("O/N"));
        assertSame(Tenor.TN, Tenor.parse("tom"));
        assertSame(Tenor.SPOT, Tenor.parse("SPOT"));
        assertSame(Tenor.SN, Tenor.parse("s/n"));
        assertEquals(Tenor.of(Tenor.Unit.WEEK, 1), Tenor.parse("SW"));
        assertEquals(Tenor.of(Tenor.Unit.MONTH, 18), Tenor.parse("18M"));
        assertEquals("3M", Tenor.parse("3m").code());
        assertTrue(Tenor.parse("ON").isPreSpot());
    }

    @Test
    void rejectsJunk() {
        assertThrows(IllegalArgumentException.class, () -> Tenor.parse("M"));
        assertThrows(IllegalArgumentException.class, () -> Tenor.parse("0M"));
        assertThrows(IllegalArgumentException.class, () -> Tenor.parse("3Q"));
        assertThrows(IllegalArgumentException.class, () -> Tenor.parse("xW"));
    }
}
