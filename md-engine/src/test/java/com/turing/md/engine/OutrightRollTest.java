package com.turing.md.engine;

import com.turing.md.common.InstrumentKey;
import com.turing.md.schema.aggregated.AggBook;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutrightRollTest {

    private static final long ONE_WEEK = InstrumentKey.outright(EngineFixture.EURUSD, 20261211);
    private static final long TOM = InstrumentKey.outright(EngineFixture.EURUSD, 20261203);
    private static final long[][] BIDS = {{1_000_000, 1_085_250}};
    private static final long[][] ASKS = {{1_000_000, 1_085_330}};

    private static EngineFixture withForwards(OutrightRoll policy) {
        EngineFixture f = new EngineFixture(new EngineConfig(1).snapshotIntervalMillis(60_000).outrightRoll(policy));
        f.snapshot(EngineFixture.LSEG, EngineFixture.SPOT, new long[][] {{1_085_000, 2_000_000}},
                new long[][] {{1_085_050, 1_000_000}});
        f.ladder(EngineFixture.LSEG, ONE_WEEK, 1, 0, BIDS, ASKS);
        f.ladder(EngineFixture.LSEG, TOM, 2, 0, BIDS, ASKS);
        f.out();
        return f;
    }

    private static AggBook lastFor(List<AggBook> out, long instrument) {
        AggBook found = null;
        for (AggBook b : out) {
            if (b.instrument() == instrument) {
                found = b;
            }
        }
        return found;
    }

    /** Updates carry removed levels with zero size. */
    private static boolean isEmptied(AggBook b) {
        for (int i = 0; i < b.bids().levelCount(); i++) {
            if (b.bids().rawQty(i) != 0) {
                return false;
            }
        }
        for (int i = 0; i < b.asks().levelCount(); i++) {
            if (b.asks().rawQty(i) != 0) {
                return false;
            }
        }
        return true;
    }

    @Test
    void clearEmptiesEveryOutrightButLeavesSpotAlone() {
        EngineFixture f = withForwards(OutrightRoll.CLEAR);
        f.roll(20261202, 20261204);
        List<AggBook> out = f.out();
        AggBook week = lastFor(out, ONE_WEEK);
        AggBook tom = lastFor(out, TOM);
        assertTrue(isEmptied(week), "1W emptied: every level in the update is a removal");
        assertNotNull(tom, "TN (now in the past) emptied too");
        assertNull(lastFor(out, EngineFixture.SPOT), "spot isn't touched by the roll message");
        assertEquals(1, f.shard.stats().rolledOutrights());
        assertEquals(1, f.shard.stats().expiredInstruments());

        // a second roll finds nothing left to clear
        f.roll(20261204, 20261205);
        assertEquals(1, f.shard.stats().rolledOutrights());
    }

    @Test
    void expiredOnlyKeepsFutureDates() {
        EngineFixture f = withForwards(OutrightRoll.EXPIRED_ONLY);
        f.roll(20261202, 20261204);
        List<AggBook> out = f.out();
        assertNull(lastFor(out, ONE_WEEK), "1W untouched");
        assertNotNull(lastFor(out, TOM));
        assertEquals(0, f.shard.stats().rolledOutrights());
        assertEquals(1, f.shard.stats().expiredInstruments());
    }

    @Test
    void freshLaddersAfterTheRollRefillTheBook() {
        EngineFixture f = withForwards(OutrightRoll.CLEAR);
        f.roll(20261202, 20261203);
        f.out();
        f.ladder(EngineFixture.LSEG, ONE_WEEK, 3, 0, BIDS, ASKS);
        AggBook b = lastFor(f.out(), ONE_WEEK);
        assertEquals(1, b.bids().levelCount());
        assertEquals(1_085_250, b.bestBid());
    }
}
