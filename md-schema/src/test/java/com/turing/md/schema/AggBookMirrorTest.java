package com.turing.md.schema;

import com.turing.md.common.Side;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggBookUpdate;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AggBookMirrorTest {

    private static final long KEY = Fixtures.EURUSD_SPOT;

    private static AggBook msg(AggBook m, long seq, long[][] bids, long[][] asks) {
        m.reset();
        m.shardId(1).shardSeq(seq).instrument(KEY);
        for (long[] b : bids) {
            m.bids().beginLevel(b[0], b[1], b[1], b[1], b[1]);
            if (b[1] > 0) {
                m.bids().addContribution(1 << 16, b[1], b[1], (byte) 0, 1, 0);
            }
        }
        for (long[] a : asks) {
            m.asks().beginLevel(a[0], a[1], a[1], a[1], a[1]);
            if (a[1] > 0) {
                m.asks().addContribution(1 << 16, a[1], a[1], (byte) 0, 1, 0);
            }
        }
        return m;
    }

    @Test
    void snapshotThenUpdatesBuildTheBook() {
        AggBookMirror m = new AggBookMirror();
        m.apply(msg(new AggBookSnapshot(), 1, new long[][] {{120, 2}, {110, 5}}, new long[][] {{130, 1}}));
        AggBookMirror.Book b = m.apply(msg(new AggBookUpdate(), 2, new long[][] {{110, 0}, {115, 3}}, new long[][] {}));
        assertTrue(b.isSynced());
        assertEquals(120, b.best(Side.BID));
        assertEquals(2, b.levels(Side.BID).size());
        assertNull(b.level(Side.BID, 110), "zero size level removed");
        assertEquals(3, b.level(Side.BID, 115).raw());
        assertEquals(1, b.level(Side.BID, 115).contributions());
        assertEquals(2, b.version());
    }

    @Test
    void newInstrumentAnnouncedByAnUpdateIsShownStraightAway() {
        AggBookMirror m = new AggBookMirror();
        // from the stream's start: the engine's first message for a book is an update
        AggBookMirror.Book b = m.apply(msg(new AggBookUpdate(), 1, new long[][] {{120, 2}}, new long[][] {}));
        assertTrue(b.isSynced());
        assertEquals(2, m.apply(msg(new AggBookUpdate(), 2, new long[][] {{121, 1}}, new long[][] {})).version());

        // joined mid-stream: same update is only part of a book
        AggBookMirror late = new AggBookMirror();
        assertFalse(late.apply(msg(new AggBookUpdate(), 9, new long[][] {{120, 2}}, new long[][] {})).isSynced());
    }

    @Test
    void gapStopsUpdatesUntilTheNextSnapshot() {
        AggBookMirror m = new AggBookMirror();
        m.apply(msg(new AggBookSnapshot(), 1, new long[][] {{120, 2}}, new long[][] {{130, 1}}));
        assertNull(m.apply(msg(new AggBookUpdate(), 3, new long[][] {{121, 1}}, new long[][] {})), "seq 2 missing");
        assertEquals(1, m.gaps());
        assertFalse(m.book(KEY).isSynced());
        assertNull(m.apply(msg(new AggBookUpdate(), 4, new long[][] {{122, 1}}, new long[][] {})));
        AggBookMirror.Book b = m.apply(msg(new AggBookSnapshot(), 5, new long[][] {{125, 9}}, new long[][] {{130, 1}}));
        assertTrue(b.isSynced());
        assertEquals(125, b.best(Side.BID));
        assertEquals(2, m.ignoredWhileOutOfSync());
    }
}
