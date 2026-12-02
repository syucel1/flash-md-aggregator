package com.turing.md.engine;

import com.turing.md.common.BookAction;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.testsupport.AllocationGate;
import com.turing.md.transport.MdPublisher;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** The engine's per-event path (apply + rebuild + diff + encode) must not allocate in steady state. */
class EngineAllocationTest {

    /** Publisher that encodes nothing and keeps nothing: we're measuring the engine, not the transport. */
    private static final class CountingPublisher implements MdPublisher {
        long count;

        @Override
        public String stream() {
            return "md.aggregated.s1";
        }

        @Override
        public long publish(MdMessage msg) {
            return count++;
        }

        @Override
        public long lastPosition() {
            return count - 1;
        }

        @Override
        public void close() {
            // nothing
        }
    }

    @Test
    void deltaToUpdateIsAllocationFree() {
        EngineFixture f = new EngineFixture();
        CountingPublisher pub = new CountingPublisher();
        EngineShard shard = new EngineShard(new EngineConfig(1).snapshotIntervalMillis(3_600_000), f.sources, pub, null);

        BookSnapshot snap = new BookSnapshot();
        snap.header().venueId(1).sourceId(SourceIds.venueOnly(1)).instrument(EngineFixture.SPOT).tsRecv(1).tsNorm(1)
                .attrs(EngineFixture.SWEEP_FIRM).flags(EventFlags.LAST_IN_BATCH);
        for (int i = 0; i < 10; i++) {
            snap.bids().addLevel(1_053_120 - i * 10L, 1_000_000);
            snap.asks().addLevel(1_053_130 + i * 10L, 1_000_000);
        }
        shard.onMessage(snap);

        BookDelta d = new BookDelta();
        d.header().venueId(1).sourceId(SourceIds.venueOnly(1)).instrument(EngineFixture.SPOT).attrs(EngineFixture.SWEEP_FIRM)
                .flags(EventFlags.LAST_IN_BATCH);
        long[] t = {2};
        AllocationGate.assertAllocationFree("engine delta -> update", () -> {
            long ts = t[0]++;
            d.header().tsRecv(ts).tsNorm(ts);
            d.set(BookAction.CHANGE, Side.BID, 1_053_120, 1_053_120, 1_000_000 + (ts & 7) * 100_000);
            shard.onMessage(d);
        });
        assertTrue(pub.count > 0);
    }
}
