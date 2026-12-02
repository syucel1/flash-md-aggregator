package com.turing.md.engine;

import com.turing.md.common.BookAction;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.Side;
import com.turing.md.common.SourceState;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggSide;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.turing.md.engine.EngineFixture.CBOE;
import static com.turing.md.engine.EngineFixture.EURUSD;
import static com.turing.md.engine.EngineFixture.LSEG;
import static com.turing.md.engine.EngineFixture.SPOT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EngineShardTest {

    private final EngineFixture f = new EngineFixture();

    private void twoSources() {
        f.snapshot(LSEG, SPOT, new long[][] {{1_053_120, 2_000_000}, {1_053_110, 5_000_000}},
                new long[][] {{1_053_130, 1_000_000}, {1_053_140, 3_000_000}});
        f.snapshot(CBOE, SPOT, new long[][] {{1_053_120, 1_000_000}},
                new long[][] {{1_053_140, 2_000_000}});
    }

    @Test
    void levelsShowPerSourceComposition() {
        twoSources();
        List<AggBook> out = f.out();
        assertEquals(2, out.size(), "one update per source snapshot");
        AggBook last = out.get(1);
        assertEquals(1_053_120, last.bestBid());
        assertEquals(1_053_130, last.bestAsk());

        AggSide bids = last.bids();
        assertEquals(1, bids.levelCount(), "only the 1.05312 bid level changed with CBOE's snapshot");
        assertEquals(3_000_000, bids.rawQty(0));
        assertEquals(3_000_000, bids.effectiveQty(0));
        assertEquals(2, bids.contribCount(0));
        // LSEG has priority 10 > CBOE 5, so it ranks first
        assertEquals(LSEG, bids.cSourceId(bids.contribStart(0)));
        assertEquals(2_000_000, bids.cQty(bids.contribStart(0)));
        assertEquals(CBOE, bids.cSourceId(bids.contribStart(0) + 1));
        assertEquals(0, bids.cRank(bids.contribStart(0)));
        assertEquals(1, bids.cRank(bids.contribStart(0) + 1));
    }

    @Test
    void onlyChangedLevelsArePublished() {
        twoSources();
        f.out();
        f.delta(CBOE, SPOT, BookAction.CHANGE, Side.ASK, 1_053_140, 4_000_000, true);
        List<AggBook> out = f.out();
        assertEquals(1, out.size());
        AggBook u = out.get(0);
        assertEquals(0, u.bids().levelCount());
        assertEquals(1, u.asks().levelCount());
        assertEquals(1_053_140, u.asks().price(0));
        assertEquals(7_000_000, u.asks().rawQty(0));
        assertEquals(CBOE, u.triggerSourceId());
    }

    @Test
    void removedLevelsArePublishedWithZeroQty() {
        twoSources();
        f.out();
        f.delta(LSEG, SPOT, BookAction.DELETE, Side.BID, 1_053_110, 0, true);
        AggBook u = f.out().get(0);
        assertEquals(1, u.bids().levelCount());
        assertEquals(1_053_110, u.bids().price(0));
        assertEquals(0, u.bids().rawQty(0));
        assertEquals(0, u.bids().contribCount(0));
    }

    @Test
    void nothingIsPublishedUntilTheEndOfAVenueBatch() {
        twoSources();
        f.out();
        f.delta(LSEG, SPOT, BookAction.CHANGE, Side.BID, 1_053_120, 3_000_000, false);
        f.delta(LSEG, SPOT, BookAction.CHANGE, Side.BID, 1_053_110, 6_000_000, false);
        assertEquals(0, f.out().size(), "half applied venue message must not be visible");
        f.delta(LSEG, SPOT, BookAction.NEW, Side.ASK, 1_053_150, 1_000_000, true);
        List<AggBook> out = f.out();
        assertEquals(1, out.size());
        assertEquals(2, out.get(0).bids().levelCount());
        assertEquals(1, out.get(0).asks().levelCount());
    }

    @Test
    void quietSourceGoesStaleThenComesBack() {
        twoSources();
        f.out();
        f.heartbeatAfter(1_000);
        assertEquals(0, f.out().size(), "not stale yet");
        f.heartbeatAfter(1_500); // > 2s since the snapshots
        List<AggBook> out = f.out();
        assertEquals(1, out.size());
        AggBook u = out.get(0);
        assertTrue((u.flags() & AggBook.FLAG_STATE_CHANGE) != 0);
        assertEquals(3_000_000, u.bids().rawQty(0), "stale liquidity still displayed");
        assertEquals(0, u.bids().effectiveQty(0), "but not effective");
        assertEquals(SourceState.STALE, f.shard.sourceState(SPOT, LSEG));

        f.delta(LSEG, SPOT, BookAction.CHANGE, Side.BID, 1_053_120, 2_000_000, true);
        assertEquals(SourceState.UP, f.shard.sourceState(SPOT, LSEG));
        assertEquals(2, f.shard.stats().staleTransitions());
    }

    @Test
    void recoveringSourceIsHiddenUntilAFreshSnapshot() {
        twoSources();
        f.out();
        f.status(LSEG, SourceState.RECOVERING);
        AggBook u = f.out().get(0);
        assertEquals(1_053_120, u.bids().price(0));
        assertEquals(1_000_000, u.bids().rawQty(0), "only CBOE left at 1.05312");
        f.status(LSEG, SourceState.UP);
        AggBook stillHidden = f.out().get(0);
        assertEquals(0, stillHidden.bids().levelCount(), "UP without a new snapshot shows nothing new");
        f.snapshot(LSEG, SPOT, new long[][] {{1_053_120, 9_000_000}}, new long[][] {{1_053_130, 1_000_000}});
        AggBook back = f.out().get(0);
        assertEquals(10_000_000, back.bids().rawQty(0));
    }

    @Test
    void crossedBooksAreFlaggedNotFixed() {
        twoSources();
        f.delta(CBOE, SPOT, BookAction.NEW, Side.BID, 1_053_135, 1_000_000, true);
        List<AggBook> out = f.out();
        AggBook u = out.get(out.size() - 1);
        assertTrue(u.isCrossed());
        assertEquals(1_053_135, u.bestBid());
        assertEquals(1_053_130, u.bestAsk());
    }

    @Test
    void spotBookFollowsTheValueDateRoll() {
        twoSources();
        f.out();
        long rolled = InstrumentKey.spot(EURUSD, 20261207);
        f.delta(LSEG, rolled, BookAction.CHANGE, Side.BID, 1_053_120, 4_000_000, true);
        assertEquals(1, f.shard.stats().spotRekeys());
        List<AggBook> out = f.out();
        boolean newHasFullLsegBook = false;
        for (AggBook b : out) {
            if (b.instrument() == rolled) {
                // the delta applied on top of the moved book: 1.05311 is still there
                newHasFullLsegBook = b.bids().levelCount() == 2;
            }
        }
        assertTrue(newHasFullLsegBook, "moved book keeps its levels");
        f.delta(LSEG, SPOT, BookAction.CHANGE, Side.BID, 1_053_120, 1, true);
        assertEquals(1, f.shard.stats().lateSpotEvents(), "late event on the old date is dropped");
    }

    @Test
    void snapshotsArePublishedPeriodicallyAndIndexed() {
        EngineFixture g = new EngineFixture(new EngineConfig(1).snapshotIntervalMillis(500));
        g.snapshot(LSEG, SPOT, new long[][] {{1_053_120, 2_000_000}}, new long[][] {{1_053_130, 1_000_000}});
        g.out();
        g.heartbeatAfter(600);
        List<AggBook> out = g.out();
        AggBook snap = out.get(out.size() - 1);
        assertTrue(snap instanceof AggBookSnapshot);
        assertEquals(1, snap.bids().levelCount());
        assertTrue(g.transport.snapshotIndex(EngineFixture.OUT).latest() >= 0);
        assertEquals(1, g.shard.stats().snapshotsPublished());
    }

    @Test
    void sameInputSameBytes() {
        EngineFixture a = new EngineFixture();
        EngineFixture b = new EngineFixture();
        for (EngineFixture x : new EngineFixture[] {a, b}) {
            x.snapshot(CBOE, SPOT, new long[][] {{1_053_120, 1_000_000}}, new long[][] {{1_053_140, 2_000_000}});
            x.snapshot(LSEG, SPOT, new long[][] {{1_053_120, 2_000_000}}, new long[][] {{1_053_130, 1_000_000}});
            x.delta(LSEG, SPOT, BookAction.NEW, Side.BID, 1_053_100, 7_000_000, true);
            x.heartbeatAfter(3_000);
        }
        List<byte[]> fa = a.transport.frames(EngineFixture.OUT);
        List<byte[]> fb = b.transport.frames(EngineFixture.OUT);
        assertEquals(fa.size(), fb.size());
        for (int i = 0; i < fa.size(); i++) {
            assertTrue(java.util.Arrays.equals(fa.get(i), fb.get(i)), "frame " + i);
        }
    }
}
