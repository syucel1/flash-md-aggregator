package com.turing.md.adapter.fix.rfs;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RfsStreamsTest {

    private static final long S = 1_000_000_000L;
    private static final RfsStreamKey ONE_M_1M = new RfsStreamKey("EUR/USD", "1M", 1_000_000);
    private static final RfsStreamKey ONE_M_5M = new RfsStreamKey("EUR/USD", "1M", 5_000_000);

    private static RfsStreams streams(long lifetime, long lead) {
        return new RfsStreams("360T", new RfsStreams.Timings(lifetime, lead, 10 * S, S, 8 * S));
    }

    private static String reqIdOf(List<RfsStreams.Action> actions, RfsStreamKey key) {
        for (RfsStreams.Action a : actions) {
            if (a instanceof RfsStreams.Request r && r.key().equals(key)) {
                return r.reqId();
            }
        }
        return null;
    }

    @Test
    void newStreamsAreRequestedOnceAndGoActiveOnTheFirstQuote() {
        RfsStreams s = streams(0, 0);
        s.desired(Set.of(ONE_M_1M, ONE_M_5M));
        List<RfsStreams.Action> first = s.due(0);
        assertEquals(2, first.size());
        String id = reqIdOf(first, ONE_M_1M);
        assertTrue(id.startsWith("360T-rfs-"));
        assertEquals(ONE_M_1M, s.keyOf(id));
        assertEquals(RfsStreams.State.PENDING, s.state(ONE_M_1M));
        assertTrue(s.due(S).isEmpty(), "nothing to do while pending");
        s.onQuote(id, 2 * S);
        assertEquals(RfsStreams.State.ACTIVE, s.state(ONE_M_1M));
        assertEquals(1, s.active());
    }

    @Test
    void pendingTooLongIsCancelledAndReRequested() {
        RfsStreams s = streams(0, 0);
        s.desired(Set.of(ONE_M_1M));
        String id = reqIdOf(s.due(0), ONE_M_1M);
        List<RfsStreams.Action> again = s.due(10 * S);
        assertEquals(new RfsStreams.Cancel(ONE_M_1M, id), again.get(0));
        String id2 = reqIdOf(again, ONE_M_1M);
        assertTrue(!id.equals(id2));
        assertNull(s.keyOf(id), "old id forgotten: its late quotes are ignored");
        assertEquals(1, s.retries());
    }

    @Test
    void rejectBacksOffAndDoubles() {
        RfsStreams s = streams(0, 0);
        s.desired(Set.of(ONE_M_1M));
        String id = reqIdOf(s.due(0), ONE_M_1M);
        s.onReject(id, "no liquidity", 0);
        assertEquals(RfsStreams.State.REJECTED, s.state(ONE_M_1M));
        assertEquals("no liquidity", s.lastReject(ONE_M_1M));
        assertTrue(s.due(S - 1).isEmpty());
        String id2 = reqIdOf(s.due(S), ONE_M_1M);
        s.onReject(id2, "again", S);
        assertTrue(s.due(S + 2 * S - 1).isEmpty(), "second backoff is 2s");
        String id3 = reqIdOf(s.due(3 * S), ONE_M_1M);
        s.onReject(id3, "again", 3 * S);
        s.onReject("not-ours", "x", 3 * S);
        assertTrue(s.due(3 * S + 4 * S - 1).isEmpty(), "then 4s");
        assertEquals(1, s.due(7 * S).size());
        // capped at 8s
        for (int i = 0; i < 5; i++) {
            String idn = reqIdOf(s.due(1_000 * S), ONE_M_1M);
            if (idn != null) {
                s.onReject(idn, "x", 1_000 * S);
            }
        }
        assertTrue(s.due(1_000 * S + 8 * S).size() == 1);
    }

    @Test
    void renewBeforeLifetimeEndsWithoutAGap() {
        RfsStreams s = streams(60 * S, 5 * S);
        s.desired(Set.of(ONE_M_1M));
        String id = reqIdOf(s.due(0), ONE_M_1M);
        for (long t = S; t < 55 * S; t += S) {
            s.onQuote(id, t);
            assertTrue(s.due(t).isEmpty(), "at " + t);
        }
        List<RfsStreams.Action> renew = s.due(55 * S);
        assertEquals(2, renew.size());
        assertTrue(renew.get(0) instanceof RfsStreams.Request, "new request first");
        assertEquals(new RfsStreams.Cancel(ONE_M_1M, id), renew.get(1));
        assertEquals(1, s.renewals());
    }

    @Test
    void silentActiveStreamIsReplaced() {
        RfsStreams s = streams(0, 0);
        s.desired(Set.of(ONE_M_1M));
        String id = reqIdOf(s.due(0), ONE_M_1M);
        s.onQuote(id, S);
        assertTrue(s.due(10 * S).isEmpty());
        List<RfsStreams.Action> a = s.due(11 * S);
        assertEquals(2, a.size());
    }

    @Test
    void droppedStreamsAreCancelledAndRollReRequestsEverything() {
        RfsStreams s = streams(0, 0);
        s.desired(Set.of(ONE_M_1M, ONE_M_5M));
        List<RfsStreams.Action> first = s.due(0);
        String id1 = reqIdOf(first, ONE_M_1M);
        String id5 = reqIdOf(first, ONE_M_5M);
        s.onQuote(id1, 1);
        s.onQuote(id5, 1);
        s.desired(Set.of(ONE_M_1M));
        assertEquals(List.of(new RfsStreams.Cancel(ONE_M_5M, id5)), s.due(2));
        assertEquals(1, s.size());

        s.onRoll();
        List<RfsStreams.Action> afterRoll = s.due(3);
        assertEquals(new RfsStreams.Cancel(ONE_M_1M, id1), afterRoll.get(0));
        assertTrue(afterRoll.get(1) instanceof RfsStreams.Request);
        assertEquals(RfsStreams.State.PENDING, s.state(ONE_M_1M));
    }

    @Test
    void sessionLossForgetsRunningRequests() {
        RfsStreams s = streams(0, 0);
        s.desired(Set.of(ONE_M_1M));
        String id = reqIdOf(s.due(0), ONE_M_1M);
        s.onSessionLost();
        assertNull(s.keyOf(id));
        List<RfsStreams.Action> a = s.due(1);
        assertEquals(1, a.size(), "no cancel for a dead session, just a new request");
        assertTrue(a.get(0) instanceof RfsStreams.Request);
    }

    @Test
    void badTimings() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new RfsStreams.Timings(10, 10, S, S, S));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new RfsStreams.Timings(0, 0, S, 2 * S, S));
    }
}
