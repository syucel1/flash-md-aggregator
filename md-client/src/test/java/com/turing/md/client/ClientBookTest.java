package com.turing.md.client;

import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.schema.aggregated.FilterProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientBookTest {

    private static final long M = 1_000_000;

    @Test
    void snapshotThenUpdatesKeepBestFirstOrder() {
        ClientBook b = new ClientBook(1, 0, FilterProfile.DISPLAY);
        b.apply(Agg.snapshot(0, 1, 1, new long[][] {{1_000_100, 2 * M}, {1_000_090, M}},
                new long[][] {{1_000_120, M}, {1_000_130, 5 * M}}), true);
        assertEquals(2, b.levelCount(Side.BID));
        assertEquals(1_000_100, b.price(Side.BID, 0));
        assertEquals(1_000_120, b.price(Side.ASK, 0));

        // new better bid, removal of the old best, new worse ask
        b.apply(Agg.update(0, 2, 1, new long[][] {{1_000_105, 3 * M}, {1_000_100, 0, 0, 0, 0}},
                new long[][] {{1_000_140, 2 * M}}), false);
        assertEquals(2, b.levelCount(Side.BID));
        assertEquals(1_000_105, b.price(Side.BID, 0));
        assertEquals(1_000_090, b.price(Side.BID, 1));
        assertEquals(3, b.levelCount(Side.ASK));
        assertEquals(1_000_140, b.price(Side.ASK, 2));
        assertEquals(4 * M, b.cumulativeQty(Side.BID, 1));
        assertEquals(2, b.version());

        // a snapshot replaces everything
        b.apply(Agg.snapshot(0, 3, 1, new long[][] {{1_000_000, M}}, new long[][] {}), true);
        assertEquals(1, b.levelCount(Side.BID));
        assertEquals(0, b.levelCount(Side.ASK));
        assertEquals(Prices.NULL, b.best(Side.ASK));
    }

    @Test
    void profileDecidesTheSize() {
        long[][] bids = {{1_000_100, 5 * M, 3 * M, 0}, {1_000_090, 2 * M, 2 * M, 2 * M}};
        ClientBook display = new ClientBook(1, 0, FilterProfile.DISPLAY);
        ClientBook effective = new ClientBook(1, 0, FilterProfile.EFFECTIVE);
        ClientBook firm = new ClientBook(1, 0, FilterProfile.FIRM_ONLY);
        for (ClientBook b : new ClientBook[] {display, effective, firm}) {
            b.apply(Agg.snapshot(0, 1, 1, bids, new long[][] {}), true);
        }
        assertEquals(5 * M, display.qty(Side.BID, 0));
        assertEquals(3 * M, effective.qty(Side.BID, 0));
        assertEquals(0, firm.qty(Side.BID, 0));
        assertEquals(1_000_090, firm.best(Side.BID), "only firm liquidity counts for the best price under FIRM_ONLY");
        assertEquals(5 * M, firm.rawQty(Side.BID, 0));
    }

    @Test
    void manyContributionsAtOneLevelGrowTheBlock() {
        ClientBook b = new ClientBook(1, 0, FilterProfile.DISPLAY);
        b.apply(Agg.snapshot(0, 1, 1, new long[][] {{1_000_100, 20 * M, 20 * M, 20 * M, 20}, {1_000_090, 3 * M, 3 * M, 3 * M, 3}},
                new long[][] {}), true);
        assertEquals(20, b.contributionCount(Side.BID, 0));
        assertEquals(0x10000 * 20, b.contributionSource(Side.BID, 0, 19));
        assertEquals(3, b.contributionCount(Side.BID, 1));
        assertEquals(M, b.contributionQty(Side.BID, 1, 2), "neighbours survive the re-layout");
        // insertion in front keeps contributions with their level
        b.apply(Agg.update(0, 2, 1, new long[][] {{1_000_110, M}}, new long[][] {}), false);
        assertEquals(20, b.contributionCount(Side.BID, 1));
        assertEquals(3, b.contributionCount(Side.BID, 2));
    }

    @Test
    void lotsOfLevelsGrowTheArrays() {
        ClientBook b = new ClientBook(1, 0, FilterProfile.DISPLAY);
        long[][] asks = new long[100][];
        for (int i = 0; i < 100; i++) {
            asks[i] = new long[] {1_000_000 + (100 - i) * 10, M};
        }
        b.apply(Agg.snapshot(0, 1, 1, new long[][] {}, asks), true);
        assertEquals(100, b.levelCount(Side.ASK));
        for (int i = 1; i < 100; i++) {
            assertTrue(b.price(Side.ASK, i - 1) < b.price(Side.ASK, i));
        }
        assertFalse(b.isCrossed());
    }
}
