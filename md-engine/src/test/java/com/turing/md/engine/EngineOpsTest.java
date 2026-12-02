package com.turing.md.engine;

import com.turing.md.common.BookAction;
import com.turing.md.common.InstrumentState;
import com.turing.md.common.Side;
import com.turing.md.common.SourceState;
import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.SimpleYaml;
import com.turing.md.engine.ranking.CriteriaRanking;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.FilterProfile;
import com.turing.md.schema.normalised.InstrumentStatus;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.turing.md.engine.EngineFixture.CBOE;
import static com.turing.md.engine.EngineFixture.EURUSD;
import static com.turing.md.engine.EngineFixture.LSEG;
import static com.turing.md.engine.EngineFixture.SPOT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Halts, crossed alerts, listener events, profiles and the config loader. */
class EngineOpsTest {

    private static final class Recorder implements EngineListener {
        final List<String> events = new ArrayList<>();

        @Override
        public void onCrossedTooLong(long instrument, long bestBid, long bestAsk, long crossedForNanos) {
            events.add("crossed " + bestBid + ">" + bestAsk);
        }

        @Override
        public void onUncrossed(long instrument, long crossedForNanos) {
            events.add("uncrossed");
        }

        @Override
        public void onSourceStateChange(long instrument, int sourceId, SourceState from, SourceState to) {
            events.add("state " + from + "->" + to);
        }

        @Override
        public void onInstrumentHalted(long instrument, int sourceId, boolean halted) {
            events.add(halted ? "halted" : "resumed");
        }
    }

    private static void book(EngineFixture f) {
        f.snapshot(LSEG, SPOT, new long[][] {{1_053_120, 2_000_000}}, new long[][] {{1_053_130, 1_000_000}});
        f.snapshot(CBOE, SPOT, new long[][] {{1_053_120, 1_000_000}}, new long[][] {{1_053_140, 2_000_000}});
    }

    @Test
    void haltedSourceStaysVisibleButIsNotEffective() {
        Recorder r = new Recorder();
        EngineFixture f = new EngineFixture(new EngineConfig(1).snapshotIntervalMillis(60_000).listener(r));
        book(f);
        f.out();
        InstrumentStatus s = new InstrumentStatus();
        s.header().venueId(1).sourceId(LSEG).instrument(SPOT).tsRecv(f.time).tsNorm(f.time).flags(EventFlags.LAST_IN_BATCH);
        s.state(InstrumentState.HALTED);
        f.shard.onMessage(s);
        AggBook u = f.out().get(0);
        assertTrue((u.flags() & AggBook.FLAG_HALTED) != 0);
        assertEquals(3_000_000, u.bids().rawQty(0));
        assertEquals(1_000_000, u.bids().effectiveQty(0), "LSEG halted: only CBOE is dealable");
        assertEquals(1_000_000, FilterProfile.EFFECTIVE.levelQty(u.bids(), 0));
        assertEquals(3_000_000, FilterProfile.DISPLAY.levelQty(u.bids(), 0));
        assertEquals(List.of("halted"), r.events);
    }

    @Test
    void crossedForTooLongRaisesOneAlertPerEpisode() {
        Recorder r = new Recorder();
        EngineFixture f = new EngineFixture(new EngineConfig(1).snapshotIntervalMillis(60_000).crossAlertMillis(300).listener(r));
        book(f);
        f.delta(CBOE, SPOT, BookAction.NEW, Side.BID, 1_053_135, 1_000_000, true);
        f.heartbeatAfter(100);
        assertTrue(r.events.isEmpty(), "crossed for a moment is normal");
        f.heartbeatAfter(300);
        f.heartbeatAfter(300);
        assertEquals(List.of("crossed 1053135>1053130"), r.events);
        f.delta(CBOE, SPOT, BookAction.DELETE, Side.BID, 1_053_135, 0, true);
        assertEquals(List.of("crossed 1053135>1053130", "uncrossed"), r.events);
        assertEquals(1, f.shard.stats().crossedAlerts());
    }

    @Test
    void stateChangesReachTheListener() {
        Recorder r = new Recorder();
        EngineFixture f = new EngineFixture(new EngineConfig(1).snapshotIntervalMillis(60_000).listener(r));
        book(f);
        f.status(LSEG, SourceState.RECOVERING);
        f.heartbeatAfter(2_500);
        assertTrue(r.events.contains("state UP->RECOVERING"), r.events.toString());
        assertTrue(r.events.contains("state UP->STALE"), "CBOE went quiet: " + r.events);
    }

    @Test
    void configLoaderBuildsShards() {
        String yaml = String.join("\n",
                "engine:",
                "  maxDepth: 10",
                "  snapshotIntervalMs: 250",
                "  crossAlertMs: 750",
                "  ranking: priority, fresh",
                "  duplicates:",
                "    default: SUM",
                "    lps:",
                "      - lpId: 7",
                "        policy: PREFER",
                "        venue: 4",
                "      - lpId: 9",
                "        policy: MAX",
                "  shards:",
                "    - id: 0",
                "      pairs: [EURUSD, GBPUSD]",
                "    - id: 1",
                "      pairs: [USDJPY]",
                "");
        List<EngineConfig> shards = EngineConfigLoader.shards(SimpleYaml.parse(yaml));
        assertEquals(2, shards.size());
        EngineConfig s0 = shards.get(0);
        assertTrue(s0.owns(EURUSD));
        assertFalse(shards.get(1).owns(EURUSD));
        assertEquals(10, s0.maxDepth());
        assertEquals(750_000_000L, s0.crossAlertNanos());
        assertTrue(s0.ranking() instanceof CriteriaRanking);
        assertEquals(DuplicatePolicy.SUM, s0.duplicatePolicy(3));
        assertEquals(DuplicatePolicy.PREFER, s0.duplicatePolicy(7));
        assertEquals(4, s0.preferredVenue(7));
        assertEquals(DuplicatePolicy.MAX, s0.duplicatePolicy(9));
        assertEquals(DuplicatePolicy.SUM, s0.duplicatePolicy(0), "anonymous liquidity is always SUM");

        String dup = yaml.replace("pairs: [USDJPY]", "pairs: [USDJPY, GBPUSD]");
        assertThrows(ConfigException.class, () -> EngineConfigLoader.shards(SimpleYaml.parse(dup)));
        assertEquals(1, EngineConfigLoader.shards(SimpleYaml.parse("engine:\n  maxDepth: 5\n")).size(), "no shards = one shard 0");
    }
}
