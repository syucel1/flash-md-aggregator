package com.turing.md.client;

import com.turing.md.schema.aggregated.FilterProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientMirrorTest {

    private static final long[][] ONE = {{1_000_000, 1_000_000}};
    private static final long[][] NONE = {};

    @Test
    void gapOnOneShardOnlyAffectsThatShard() {
        ClientMirror m = new ClientMirror(FilterProfile.DISPLAY);
        assertEquals(ClientMirror.Outcome.APPLIED, m.apply(Agg.snapshot(0, 1, 10, ONE, NONE), true));
        assertEquals(ClientMirror.Outcome.APPLIED, m.apply(Agg.snapshot(1, 1, 20, ONE, NONE), true));
        // shard 0 skips seq 2
        assertEquals(ClientMirror.Outcome.IGNORED, m.apply(Agg.update(0, 3, 10, ONE, NONE), true));
        assertFalse(m.book(10).isSynced());
        assertTrue(m.book(20).isSynced(), "other shard untouched");
        assertEquals(ClientMirror.Outcome.APPLIED, m.apply(Agg.update(1, 2, 20, ONE, NONE), true));
        assertEquals(ClientMirror.Outcome.IGNORED, m.apply(Agg.update(0, 4, 10, ONE, NONE), true));
        assertEquals(ClientMirror.Outcome.RESYNCED, m.apply(Agg.snapshot(0, 5, 10, ONE, NONE), true));
        assertTrue(m.book(10).isSynced());
        assertEquals(1, m.gaps());
        assertEquals(2, m.ignored());
    }

    @Test
    void unwantedInstrumentsStillCountForTheSequence() {
        ClientMirror m = new ClientMirror(FilterProfile.DISPLAY);
        m.apply(Agg.snapshot(0, 1, 10, ONE, NONE), true);
        assertEquals(ClientMirror.Outcome.NOT_WANTED, m.apply(Agg.update(0, 2, 99, ONE, NONE), false));
        assertEquals(ClientMirror.Outcome.APPLIED, m.apply(Agg.update(0, 3, 10, ONE, NONE), true));
        assertEquals(0, m.gaps());
        assertEquals(1, m.size());
    }

    @Test
    void startingOnAnUpdateKeepsItButWaitsForTheSnapshotOfOthers() {
        ClientMirror m = new ClientMirror(FilterProfile.DISPLAY);
        assertEquals(ClientMirror.Outcome.APPLIED, m.apply(Agg.update(0, 7, 10, ONE, NONE), true));
        assertFalse(m.book(10).isSynced(), "partial: only what that update said");
        assertEquals(ClientMirror.Outcome.IGNORED, m.apply(Agg.update(0, 8, 11, ONE, NONE), true),
                "second instrument's first message is an update mid-stream: wait for its snapshot");
        assertEquals(ClientMirror.Outcome.RESYNCED, m.apply(Agg.snapshot(0, 9, 10, ONE, NONE), true));
    }

    @Test
    void newBooksAnnouncedByAnUpdateAreCompleteWhenWeAreInSync() {
        ClientMirror m = new ClientMirror(FilterProfile.DISPLAY);
        m.apply(Agg.snapshot(0, 40, 10, ONE, NONE), true);          // joined at a snapshot cycle
        assertEquals(ClientMirror.Outcome.APPLIED, m.apply(Agg.update(0, 41, 11, ONE, NONE), true));
        assertTrue(m.book(11).isSynced());
        assertEquals(ClientMirror.Outcome.APPLIED, m.apply(Agg.update(0, 42, 11, ONE, NONE), true));

        ClientMirror fromStart = new ClientMirror(FilterProfile.DISPLAY);
        fromStart.apply(Agg.update(0, 1, 10, ONE, NONE), true);      // stream's very first message
        assertTrue(fromStart.book(10).isSynced());

        // after a gap, a book first seen is not trusted
        m.apply(Agg.update(0, 50, 10, ONE, NONE), true);
        assertEquals(ClientMirror.Outcome.IGNORED, m.apply(Agg.update(0, 51, 12, ONE, NONE), true));
        assertTrue(!m.book(12).isSynced());
    }

    @Test
    void retainDropsBooks() {
        ClientMirror m = new ClientMirror(FilterProfile.DISPLAY);
        m.apply(Agg.snapshot(0, 1, 10, ONE, NONE), true);
        m.apply(Agg.snapshot(0, 2, 11, ONE, NONE), true);
        m.retain(k -> k == 11);
        assertEquals(1, m.size());
        assertEquals(null, m.book(10));
    }
}
