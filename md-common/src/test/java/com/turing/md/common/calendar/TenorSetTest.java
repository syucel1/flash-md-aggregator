package com.turing.md.common.calendar;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenorSetTest {

    @Test
    void sortedShortestFirstWithoutSpotOrDuplicates() {
        TenorSet s = TenorSet.parse("1Y, 1M M1 SP 1W,ON, 3M 2W TN SN 12M 4W");
        assertEquals("ON,TN,SN,1W,2W,4W,1M,3M,12M,1Y", s.toSpec());
        assertFalse(s.contains(Tenor.SPOT));
        assertTrue(s.contains(Tenor.parse("1M")));
    }

    @Test
    void defaultIsTheOq7Proposal() {
        assertEquals("SN,1W,2W,1M,2M,3M,6M,1Y", TenorSet.DEFAULT.toSpec());
        assertEquals(8, TenorSet.DEFAULT.size());
    }

    @Test
    void emptyAndInvalid() {
        assertTrue(TenorSet.parse("").isEmpty());
        assertTrue(TenorSet.parse(null).isEmpty());
        assertTrue(TenorSet.parse("SP").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> TenorSet.parse("1M,BROKEN"));
        assertThrows(IllegalArgumentException.class, () -> TenorSet.parse("1M,soon"));
    }

    @Test
    void equality() {
        assertEquals(TenorSet.parse("1M,1W"), TenorSet.of(List.of(Tenor.parse("1W"), TenorCodes.parse("M1"))));
    }
}
