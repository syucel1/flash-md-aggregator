package com.turing.md.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LiquidityAttrsTest {

    @Test
    void allCombinationsRoundTrip() {
        for (LiquidityType t : LiquidityType.values()) {
            for (Firmness f : Firmness.values()) {
                for (EntryKind k : EntryKind.values()) {
                    byte a = LiquidityAttrs.of(t, f, k);
                    assertEquals(t, LiquidityAttrs.liquidityType(a));
                    assertEquals(f, LiquidityAttrs.firmness(a));
                    assertEquals(k, LiquidityAttrs.entryKind(a));
                    assertFalse(LiquidityAttrs.isIndicative(a));
                    byte ind = LiquidityAttrs.withIndicative(a, true);
                    assertTrue(LiquidityAttrs.isIndicative(ind));
                    assertEquals(k, LiquidityAttrs.entryKind(ind));
                    assertEquals(a, LiquidityAttrs.withIndicative(ind, false));
                }
            }
        }
    }

    @Test
    void readableToString() {
        assertEquals("S/F/L", LiquidityAttrs.toString(LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL)));
        byte fa = LiquidityAttrs.of(LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, EntryKind.QUOTE);
        assertEquals("FA/LL/Q/OFF", LiquidityAttrs.toString(LiquidityAttrs.withOffMarket(fa, true)));
    }

    @Test
    void sourceIdsPackVenueAndSlot() {
        int s = SourceIds.of(2, 7);
        assertEquals(2, SourceIds.venueId(s));
        assertEquals(7, SourceIds.lpSlot(s));
        assertEquals(0, SourceIds.lpSlot(SourceIds.venueOnly(3)));
    }
}
