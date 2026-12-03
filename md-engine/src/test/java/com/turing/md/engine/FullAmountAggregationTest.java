package com.turing.md.engine;

import com.turing.md.common.Firmness;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.Prices;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggSide;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.turing.md.engine.EngineFixture.CBOE;
import static com.turing.md.engine.EngineFixture.LSEG;
import static com.turing.md.engine.EngineFixture.SPOT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Full amount ladders and duplicate LPs, built around the worked example in design doc 03 §9:
 * EUR/USD offers from two CLOBs plus BankA streaming through 360T and directly.
 */
class FullAmountAggregationTest {

    private static final int T360_BANKA = SourceIds.of(3, 1);
    private static final int BANKA_DIRECT = SourceIds.venueOnly(4);
    private static final int BANKA_LP = 7;
    private static final long[][] NONE = new long[0][];

    private static SourceRegistry registry() {
        return new SourceRegistry()
                .add(new SourceInfo(LSEG, "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(CBOE, "CBOEFX", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 5, 2_000))
                .add(new SourceInfo(T360_BANKA, "360T:BankA", BANKA_LP, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000))
                .add(new SourceInfo(BANKA_DIRECT, "BankA", BANKA_LP, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000));
    }

    /** The doc 03 §9 market, offers only; returns the aggregated ask side as finally published. */
    private static AggSide workedExample(EngineConfig config) {
        EngineFixture f = new EngineFixture(config, registry());
        f.snapshot(LSEG, SPOT, NONE, new long[][] {{1_053_150, 2_000_000}, {1_053_160, 3_000_000}});
        f.snapshot(CBOE, SPOT, NONE, new long[][] {{1_053_150, 1_000_000}});
        f.ladder(T360_BANKA, SPOT, 1, 0, NONE, new long[][] {{1_000_000, 1_053_150}, {5_000_000, 1_053_170}});
        f.ladder(BANKA_DIRECT, SPOT, 2, 0, NONE, new long[][] {{1_000_000, 1_053_150}, {5_000_000, 1_053_160}, {10_000_000, 1_053_180}});
        f.out();
        // force a full picture: a snapshot cycle publishes every level
        f.heartbeatAfter(1_000);
        List<AggBook> out = f.out();
        return out.get(out.size() - 1).asks();
    }

    private static EngineConfig cfg() {
        return new EngineConfig(1).snapshotIntervalMillis(500);
    }

    private static long[] column(AggSide s, boolean effective) {
        long[] v = new long[s.levelCount()];
        for (int i = 0; i < v.length; i++) {
            v[i] = effective ? s.effectiveQty(i) : s.rawQty(i);
        }
        return v;
    }

    @Test
    void workedExampleFromTheDesignDoc() {
        AggSide asks = workedExample(cfg());
        assertEquals(4, asks.levelCount());
        assertEquals(1_053_150, asks.price(0));
        assertEquals(1_053_180, asks.price(3));
        assertEquals(List.of(5_000_000L, 8_000_000L, 5_000_000L, 10_000_000L), boxed(column(asks, false)), "raw");
        assertEquals(List.of(4_000_000L, 7_000_000L, 0L, 5_000_000L), boxed(column(asks, true)), "effective");
        // cumulative effective = what is really dealable: 6m sweepable + one 10m ticket from BankA
        long cum = 0;
        for (long e : column(asks, true)) {
            cum += e;
        }
        assertEquals(16_000_000, cum, "a naive sum would claim 28m");
    }

    @Test
    void duplicateMemberIsMarked() {
        AggSide asks = workedExample(cfg());
        int dups = 0;
        int level17 = 2;
        for (int c = asks.contribStart(level17); c < asks.contribStart(level17) + asks.contribCount(level17); c++) {
            assertEquals(T360_BANKA, asks.cSourceId(c));
            assertTrue(LiquidityAttrs.isDuplicate(asks.cAttrs(c)), "360T:BankA 5m at .17 adds nothing: LP 7 is already at 5m");
            assertEquals(0, asks.cEffQty(c));
            dups++;
        }
        assertEquals(1, dups);
        // at .16 BankA direct carries the group's increment (5m - 1m)
        for (int c = asks.contribStart(1); c < asks.contribStart(1) + asks.contribCount(1); c++) {
            if (asks.cSourceId(c) == BANKA_DIRECT) {
                assertEquals(4_000_000, asks.cEffQty(c));
                assertFalse(LiquidityAttrs.isDuplicate(asks.cAttrs(c)));
            }
        }
    }

    @Test
    void sumPolicyTreatsTheLpAsTwoIndependentSources() {
        AggSide asks = workedExample(cfg().duplicatePolicy(BANKA_LP, DuplicatePolicy.SUM));
        assertEquals(List.of(5_000_000L, 7_000_000L, 4_000_000L, 5_000_000L), boxed(column(asks, true)));
    }

    @Test
    void preferPolicyCountsOnlyThePreferredVenue() {
        AggSide via360 = workedExample(cfg().preferVenue(BANKA_LP, 3));
        assertEquals(List.of(4_000_000L, 3_000_000L, 4_000_000L, 0L), boxed(column(via360, true)), "only the 360T stream counts");
        AggSide direct = workedExample(cfg().preferVenue(BANKA_LP, 4));
        assertEquals(List.of(4_000_000L, 7_000_000L, 0L, 5_000_000L), boxed(column(direct, true)));
    }

    @Test
    void ladderIsReplacedWholesaleAndCancelled() {
        EngineFixture f = new EngineFixture(cfg(), registry());
        f.ladder(BANKA_DIRECT, SPOT, 1, 0, new long[][] {{1_000_000, 1_053_120}}, new long[][] {{1_000_000, 1_053_130}});
        f.ladder(BANKA_DIRECT, SPOT, 2, 0, new long[][] {{5_000_000, 1_053_110}}, NONE);
        List<AggBook> out = f.out();
        AggBook last = out.get(out.size() - 1);
        assertEquals(1_053_110, last.bestBid(), "new ladder replaces the old one");
        assertEquals(Prices.NULL, last.bestAsk(), "no asks in the new ladder");
        f.cancel(BANKA_DIRECT, SPOT);
        out = f.out();
        assertEquals(Prices.NULL, out.get(0).bestBid());
        assertEquals(1, f.shard.stats().quoteCancels());
    }

    @Test
    void expiredLadderIsPulledOnTheNextHeartbeat() {
        EngineFixture f = new EngineFixture(new EngineConfig(1).snapshotIntervalMillis(60_000), registry());
        long expiry = f.time + 500 * EngineFixture.MS;
        f.ladder(BANKA_DIRECT, SPOT, 1, expiry, new long[][] {{1_000_000, 1_053_120}}, NONE);
        f.out();
        f.heartbeatAfter(100);
        assertEquals(0, f.out().size(), "still valid");
        f.heartbeatAfter(600);
        List<AggBook> out = f.out();
        assertEquals(1, out.size());
        assertEquals(0, out.get(0).bids().rawQty(0), "level removed");
        assertEquals(1, f.shard.stats().expiredQuotes());
    }

    @Test
    void staleGroupMemberIsNotADuplicate() {
        EngineFixture f = new EngineFixture(cfg(), registry());
        f.ladder(T360_BANKA, SPOT, 1, 0, NONE, new long[][] {{1_000_000, 1_053_150}});
        f.heartbeatAfter(2_500); // 360T:BankA goes stale
        f.ladder(BANKA_DIRECT, SPOT, 2, 0, NONE, new long[][] {{1_000_000, 1_053_150}});
        List<AggBook> out = f.out();
        AggSide asks = out.get(out.size() - 1).asks();
        assertEquals(2_000_000, asks.rawQty(0));
        assertEquals(1_000_000, asks.effectiveQty(0));
        for (int c = asks.contribStart(0); c < asks.contribStart(0) + asks.contribCount(0); c++) {
            assertFalse(LiquidityAttrs.isDuplicate(asks.cAttrs(c)), "the stale member is stale, not a duplicate");
        }
    }

    private static List<Long> boxed(long[] v) {
        List<Long> l = new ArrayList<>();
        for (long x : v) {
            l.add(x);
        }
        return l;
    }
}
