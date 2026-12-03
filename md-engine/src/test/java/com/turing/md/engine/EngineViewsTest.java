package com.turing.md.engine;

import com.turing.md.common.Firmness;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.Prices;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.SourceState;
import com.turing.md.engine.view.SizeBands;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.schema.aggregated.AggViews;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.transport.StartPosition;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Views published by the shard next to the books. */
class EngineViewsTest {

    private static final int BANK_A = SourceIds.of(3, 7);
    private static final long M = 1_000_000;

    private static EngineFixture fixture(SizeBands bands) {
        SourceRegistry sources = new SourceRegistry()
                .add(new SourceInfo(EngineFixture.LSEG, "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(EngineFixture.CBOE, "CBOEFX", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 5, 2_000))
                .add(new SourceInfo(BANK_A, "360T:BankA", 7, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000));
        return new EngineFixture(new EngineConfig(1).snapshotIntervalMillis(500).sizeBands(bands), sources);
    }

    private static List<AggViews> views(EngineFixture f) {
        List<AggViews> out = new ArrayList<>();
        f.transport.subscribe(EngineFixture.OUT, (m, p) -> {
            if (m instanceof AggViews v) {
                AggViews copy = new AggViews();
                ByteArrayBuffer b = new ByteArrayBuffer();
                v.encode(b);
                copy.decode(b);
                out.add(copy);
            }
        }, StartPosition.earliest()).poll(Integer.MAX_VALUE);
        return out;
    }

    private static void market(EngineFixture f) {
        f.snapshot(EngineFixture.LSEG, EngineFixture.SPOT, new long[][] {{1_053_120, 2 * M}}, new long[][] {{1_053_150, 2 * M},
            {1_053_160, 3 * M}});
        f.ladder(BANK_A, EngineFixture.SPOT, 1, 0, new long[][] {{M, 1_053_125}, {5 * M, 1_053_110}},
                new long[][] {{M, 1_053_150}, {5 * M, 1_053_160}});
    }

    @Test
    void noBandsNoViews() {
        EngineFixture f = fixture(new SizeBands());
        market(f);
        assertEquals(0, views(f).size());
        assertEquals(0, f.shard.stats().viewsPublished());
    }

    @Test
    void viewsFollowTheBookAndOnlyWhenTheyChange() {
        EngineFixture f = fixture(new SizeBands().fallback(M, 5 * M).allocations(true));
        market(f);
        List<AggViews> v = views(f);
        AggViews last = v.get(v.size() - 1);
        assertEquals(2, last.bandCount());
        // 5m ask: sweep 2m@150 + 3m@160 = 156; FA BankA 5m@160; combined: sweep 2m@150, BankA 1m@150 -> 5m ticket
        assertEquals(1_053_156, last.sweepVwap(1, 1));
        assertEquals(1_053_160, last.faPrice(1, 1));
        assertEquals(BANK_A, last.faSource(1, 1));
        assertTrue(last.combinedVwap(1, 1) <= last.sweepVwap(1, 1));
        assertTrue(last.allocationCount() > 0);
        // bid 1m: BankA's 1m rung at 125 beats LSEG 120
        assertEquals(1_053_125, last.combinedVwap(0, 0));
        assertEquals(Prices.NULL, last.sweepVwap(1, 0), "only 2m sweepable bid: 5m can't be filled");

        int before = v.size();
        // same LSEG snapshot again: book state identical, views unchanged -> nothing new
        f.snapshot(EngineFixture.LSEG, EngineFixture.SPOT, new long[][] {{1_053_120, 2 * M}}, new long[][] {{1_053_150, 2 * M},
            {1_053_160, 3 * M}});
        assertEquals(before, views(f).size());

        // the views keep their own sequence and don't disturb the books' gap detection
        AggBookMirror mirror = new AggBookMirror();
        f.transport.subscribe(EngineFixture.OUT, (m, p) -> {
            if (m instanceof AggBook b) {
                mirror.apply(b);
            }
        }, StartPosition.earliest()).poll(Integer.MAX_VALUE);
        assertEquals(0, mirror.gaps());
        for (int i = 1; i < v.size(); i++) {
            assertEquals(v.get(i - 1).viewSeq() + 1, v.get(i).viewSeq());
        }
    }

    @Test
    void snapshotCycleRepublishesViews() {
        EngineFixture f = fixture(new SizeBands().fallback(M));
        market(f);
        int before = views(f).size();
        f.heartbeatAfter(600);
        List<AggViews> v = views(f);
        assertEquals(before + 1, v.size());
        assertTrue(v.get(v.size() - 1).isSnapshot());
    }

    @Test
    void staleSourcesDropOutOfTheViews() {
        EngineFixture f = fixture(new SizeBands().fallback(5 * M));
        market(f);
        f.status(BANK_A, SourceState.STALE);
        List<AggViews> v = views(f);
        AggViews last = v.get(v.size() - 1);
        assertEquals(Prices.NULL, last.faPrice(0, 1), "a stale FA stream is no ticket");
        assertEquals(1_053_156, last.combinedVwap(0, 1), "combined falls back to sweeping");
    }
}
