package com.turing.md.testsupport;

import com.turing.md.common.BookAction;
import com.turing.md.common.Side;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.Heartbeat;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.SnapshotIndex;
import com.turing.md.transport.StartPosition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Behaviour every {@link MdTransport} must have. Each implementation's test extends this
 * (in-memory, Chronicle now; Aeron later), so swapping transports can't silently change semantics.
 */
public abstract class TransportContract {

    protected static final String STREAM = "md.test";

    protected MdTransport transport;

    /** Fresh, empty transport. */
    protected abstract MdTransport create();

    /** Close and open the same storage again (persistence check). In-memory may return the same instance. */
    protected abstract MdTransport reopen(MdTransport current);

    @BeforeEach
    void setUpTransport() {
        transport = create();
    }

    @AfterEach
    void tearDownTransport() {
        if (transport != null) {
            transport.close();
        }
    }

    private static BookDelta delta(BookDelta d, long qty) {
        d.reset();
        d.header().venueId(1).sourceId(1 << 16).venueSeq(qty);
        d.set(BookAction.NEW, Side.BID, qty, 1_000_000 + qty, qty);
        return d;
    }

    private static List<Long> readAll(MdSubscription sub, List<Long> into) {
        while (sub.poll(16) > 0) {
            // keep going
        }
        return into;
    }

    private MdSubscription collect(StartPosition from, List<Long> qtys) {
        return transport.subscribe(STREAM, (MdMessage m, long pos) -> {
            if (m instanceof BookDelta d) {
                qtys.add(d.qty());
            }
        }, from);
    }

    @Test
    void earliestReadsEverythingInOrderWithIncreasingPositions() {
        MdPublisher pub = transport.publisher(STREAM);
        BookDelta d = new BookDelta();
        long prev = -1;
        for (int i = 1; i <= 100; i++) {
            long pos = pub.publish(delta(d, i));
            assertTrue(pos > prev, "positions increase");
            prev = pos;
        }
        assertEquals(prev, pub.lastPosition());

        List<Long> got = new ArrayList<>();
        MdSubscription sub = collect(StartPosition.earliest(), got);
        readAll(sub, got);
        assertEquals(100, got.size());
        for (int i = 0; i < 100; i++) {
            assertEquals(i + 1, (long) got.get(i));
        }
        assertEquals(prev, sub.position());
    }

    @Test
    void reusedInstanceDoesNotLeakBetweenMessages() {
        MdPublisher pub = transport.publisher(STREAM);
        BookDelta d = new BookDelta();
        pub.publish(delta(d, 5));
        pub.publish(delta(d, 6));
        List<Long> got = new ArrayList<>();
        readAll(collect(StartPosition.earliest(), got), got);
        assertEquals(List.of(5L, 6L), got);
    }

    @Test
    void latestOnlySeesNewMessages() {
        MdPublisher pub = transport.publisher(STREAM);
        BookDelta d = new BookDelta();
        pub.publish(delta(d, 1));
        List<Long> got = new ArrayList<>();
        MdSubscription sub = collect(StartPosition.latest(), got);
        assertEquals(0, sub.poll(10));
        pub.publish(delta(d, 2));
        readAll(sub, got);
        assertEquals(List.of(2L), got);
    }

    @Test
    void atPositionIsInclusive() {
        MdPublisher pub = transport.publisher(STREAM);
        BookDelta d = new BookDelta();
        long[] pos = new long[5];
        for (int i = 0; i < 5; i++) {
            pos[i] = pub.publish(delta(d, i));
        }
        List<Long> got = new ArrayList<>();
        readAll(collect(StartPosition.at(pos[2]), got), got);
        assertEquals(List.of(2L, 3L, 4L), got);
    }

    @Test
    void subscribersAreIndependent() {
        MdPublisher pub = transport.publisher(STREAM);
        BookDelta d = new BookDelta();
        for (int i = 0; i < 10; i++) {
            pub.publish(delta(d, i));
        }
        List<Long> a = new ArrayList<>();
        List<Long> b = new ArrayList<>();
        MdSubscription sa = collect(StartPosition.earliest(), a);
        MdSubscription sb = collect(StartPosition.earliest(), b);
        assertEquals(3, sa.poll(3));
        readAll(sb, b);
        readAll(sa, a);
        assertEquals(10, a.size());
        assertEquals(a, b);
    }

    @Test
    void lateJoinerStartsAtLatestSnapshotOrEarliest() {
        MdPublisher pub = transport.publisher(STREAM);
        SnapshotIndex idx = transport.snapshotIndex(STREAM);
        BookDelta d = new BookDelta();
        pub.publish(delta(d, 1));
        List<Long> got = new ArrayList<>();
        readAll(collect(StartPosition.atLatestSnapshot(), got), got);
        assertEquals(List.of(1L), got, "no snapshot recorded yet -> earliest");

        pub.publish(delta(d, 2));
        long snap = pub.publish(delta(d, 3));
        idx.record(snap);
        pub.publish(delta(d, 4));
        assertEquals(snap, idx.latest());

        List<Long> late = new ArrayList<>();
        readAll(collect(StartPosition.atLatestSnapshot(), late), late);
        assertEquals(List.of(3L, 4L), late);
    }

    @Test
    void dataSurvivesReopen() {
        MdPublisher pub = transport.publisher(STREAM);
        BookDelta d = new BookDelta();
        pub.publish(delta(d, 7));
        pub.publish(new Heartbeat());
        pub.close();
        transport = reopen(transport);

        List<Long> got = new ArrayList<>();
        int[] heartbeats = {0};
        MdSubscription sub = transport.subscribe(STREAM, (m, p) -> {
            if (m instanceof BookDelta bd) {
                got.add(bd.qty());
            } else if (m instanceof Heartbeat) {
                heartbeats[0]++;
            }
        }, StartPosition.earliest());
        while (sub.poll(16) > 0) {
            // drain
        }
        assertEquals(List.of(7L), got);
        assertEquals(1, heartbeats[0]);
    }
}
