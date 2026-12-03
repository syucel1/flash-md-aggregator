package com.turing.md.engine.book;

import com.turing.md.common.Side;
import com.turing.md.schema.normalised.LadderRungs;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LadderBookTest {

    private static LadderRungs rungs(long[][] r) {
        LadderRungs out = new LadderRungs();
        for (long[] x : r) {
            out.add(x[0], x[1]);
        }
        return out;
    }

    @Test
    void levelsRawAndCumulativeEffective() {
        LadderBook b = new LadderBook();
        b.load(1, 0, rungs(new long[][] {}), rungs(new long[][] {{1_000_000, 150}, {5_000_000, 160}, {10_000_000, 180}, {3_000_000, 160}}));
        assertEquals(3, b.levelCount(Side.ASK));
        assertEquals(150, b.price(Side.ASK, 0));
        assertEquals(160, b.price(Side.ASK, 1));
        assertEquals(8_000_000, b.rawQty(Side.ASK, 1), "two rungs at .160 show as 8m raw");
        assertEquals(1_000_000, b.cumulativeEffective(Side.ASK, 0));
        assertEquals(5_000_000, b.cumulativeEffective(Side.ASK, 1), "but only the 5m rung can be dealt");
        assertEquals(10_000_000, b.cumulativeEffective(Side.ASK, 2));
        assertEquals(10_000_000, b.maxSize(Side.ASK));
        assertTrue(b.hasCumulativeEffective());
    }

    @Test
    void bidSideSortsHighestFirst() {
        LadderBook b = new LadderBook();
        b.load(1, 0, rungs(new long[][] {{1_000_000, 120}, {5_000_000, 110}}), rungs(new long[][] {}));
        assertEquals(120, b.price(Side.BID, 0));
        assertEquals(5_000_000, b.cumulativeEffective(Side.BID, 1));
    }

    @Test
    void priceForSizePicksTheSmallestRungThatCovers() {
        LadderBook b = new LadderBook();
        b.load(1, 0, rungs(new long[][] {}), rungs(new long[][] {{1_000_000, 150}, {5_000_000, 160}, {10_000_000, 180}}));
        assertEquals(150, b.priceForSize(Side.ASK, 1_000_000));
        assertEquals(160, b.priceForSize(Side.ASK, 2_000_000));
        assertEquals(180, b.priceForSize(Side.ASK, 10_000_000));
        assertEquals(Long.MIN_VALUE, b.priceForSize(Side.ASK, 25_000_000));
    }

    @Test
    void expiryAndClear() {
        LadderBook b = new LadderBook();
        b.load(9, 1_000, rungs(new long[][] {{1, 1}}), rungs(new long[][] {}));
        assertFalse(b.isExpired(1_000));
        assertTrue(b.isExpired(1_001));
        b.clear();
        assertTrue(b.isEmpty());
        assertFalse(b.isExpired(5_000), "no quote, nothing to expire");
    }

    @Test
    void junkRungsAreIgnored() {
        LadderBook b = new LadderBook();
        b.load(1, 0, rungs(new long[][] {{0, 120}, {1_000_000, 0}, {2_000_000, 119}}), rungs(new long[][] {}));
        assertEquals(1, b.levelCount(Side.BID));
        assertEquals(2_000_000, b.rawQty(Side.BID, 0));
    }
}
