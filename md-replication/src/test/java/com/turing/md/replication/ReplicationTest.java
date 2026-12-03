package com.turing.md.replication;

import com.turing.md.client.InstrumentSelector;
import com.turing.md.client.MdClient;
import com.turing.md.common.CcyPair;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.Side;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggBookUpdate;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Two hosts in one JVM: two in-memory transports and a real TCP connection over loopback. */
class ReplicationTest {

    private static final String STREAM = "md.aggregated.s0";
    private static final long SPOT = InstrumentKey.spot(CcyPair.parse("EURUSD"), 20261204);

    @TempDir
    Path dir;

    private final InMemoryTransport hostA = new InMemoryTransport();
    private final InMemoryTransport hostC = new InMemoryTransport();
    private final MdPublisher primary = hostA.publisher(STREAM);
    private final List<AutoCloseable> closeMe = new ArrayList<>();
    private long seq;

    @AfterEach
    void tearDown() throws Exception {
        for (int i = closeMe.size() - 1; i >= 0; i--) {
            closeMe.get(i).close();
        }
    }

    private ReplicationSource source(Set<String> streams) throws Exception {
        ReplicationSource s = new ReplicationSource(hostA, new ReplicationSource.Settings(0, streams, 20_000_000L,
                StartPosition.earliest()), System::nanoTime);
        closeMe.add(s);
        return s;
    }

    private ReplicationSink sink(ReplicationSource src, InMemoryTransport local, PositionStore store) {
        ReplicationSink k = new ReplicationSink(local, new ReplicationSink.Settings("127.0.0.1", src.port(), STREAM, 10,
                2_000_000_000L, 20_000_000L, 200_000_000L), store, System::nanoTime).start();
        closeMe.add(k);
        return k;
    }

    private long publish(boolean snapshot, long bid) {
        AggBook m = snapshot ? new AggBookSnapshot() : new AggBookUpdate();
        m.reset();
        m.shardId(0).shardSeq(++seq).instrument(SPOT).tsAgg(1_796_216_000_000_000_000L + seq);
        m.bids().beginLevel(bid, 1_000_000, 1_000_000, 1_000_000, 1_000_000);
        m.bids().addContribution(1 << 16, 1_000_000, 1_000_000, (byte) 0, 1, 0);
        return primary.publish(m);
    }

    private static List<byte[]> encoded(InMemoryTransport t) {
        List<byte[]> out = new ArrayList<>();
        t.subscribe(STREAM, (MdMessage m, long p) -> {
            ByteArrayBuffer b = new ByteArrayBuffer();
            m.encode(b);
            out.add(b.toByteArray());
        }, StartPosition.earliest()).poll(Integer.MAX_VALUE);
        return out;
    }

    private static void await(BooleanSupplier cond, String what) throws InterruptedException {
        long end = System.currentTimeMillis() + 5_000;
        while (!cond.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("timed out: " + what);
            }
            Thread.sleep(5);
        }
    }

    @Test
    void replicaIsByteIdenticalAndKeepsUp() throws Exception {
        ReplicationSource src = source(Set.of(STREAM));
        for (int i = 0; i < 50; i++) {
            publish(i == 0, 1_085_000 + i);
        }
        ReplicationSink k = sink(src, hostC, PositionStore.inMemory());
        await(() -> k.applied() == 50, "first 50");
        for (int i = 0; i < 25; i++) {
            publish(false, 1_086_000 + i);
        }
        await(() -> k.applied() == 75, "live tail");
        List<byte[]> a = encoded(hostA);
        List<byte[]> c = encoded(hostC);
        assertEquals(a.size(), c.size());
        for (int i = 0; i < a.size(); i++) {
            assertArrayEquals(a.get(i), c.get(i), "message " + i);
        }
        assertEquals(ReplicationSink.State.STREAMING, k.state());
        await(() -> k.sourceLagNanos() >= 0, "heartbeats arrive while idle");
        assertTrue(src.messagesSent() >= 75);
    }

    @Test
    void snapshotCyclesAreMarkedOnTheReplica() throws Exception {
        ReplicationSource src = source(Set.of(STREAM));
        ReplicationSink k = sink(src, hostC, PositionStore.inMemory());
        publish(true, 1_085_000);
        publish(false, 1_085_001);
        long cycle = publish(true, 1_085_100);
        hostA.snapshotIndex(STREAM).record(cycle);
        publish(false, 1_085_101);
        await(() -> k.marks() == 1, "mark");
        long localCycle = hostC.snapshotIndex(STREAM).latest();
        // reading the replica from its snapshot index starts at the replicated snapshot
        List<Long> bids = new ArrayList<>();
        hostC.subscribe(STREAM, (MdMessage m, long p) -> bids.add(((AggBook) m).bids().price(0)), StartPosition.at(localCycle))
                .poll(Integer.MAX_VALUE);
        assertEquals(List.of(1_085_100L, 1_085_101L), bids);
    }

    @Test
    void restartResumesWithoutLossOrDuplicates() throws Exception {
        ReplicationSource src = source(Set.of(STREAM));
        PositionStore store = PositionStore.file(dir.resolve("md.aggregated.s0.pos"));
        ReplicationSink first = sink(src, hostC, store);
        for (int i = 0; i < 30; i++) {
            publish(i == 0, 1_085_000 + i);
        }
        await(() -> first.applied() == 30, "first run");
        first.close();
        closeMe.remove(first);
        assertEquals(first.lastApplied(), store.load(), "position saved on close");

        for (int i = 0; i < 20; i++) {
            publish(false, 1_090_000 + i); // while the replica is down
        }
        ReplicationSink second = sink(src, hostC, PositionStore.file(dir.resolve("md.aggregated.s0.pos")));
        await(() -> second.applied() == 20, "only what was missed");
        List<byte[]> a = encoded(hostA);
        List<byte[]> c = encoded(hostC);
        assertEquals(50, c.size());
        for (int i = 0; i < 50; i++) {
            assertTrue(Arrays.equals(a.get(i), c.get(i)), "message " + i);
        }
    }

    @Test
    void sourceGoingAwayIsSurvived() throws Exception {
        ReplicationSource src = source(Set.of(STREAM));
        int port = src.port();
        ReplicationSink k = sink(src, hostC, PositionStore.inMemory());
        publish(true, 1_085_000);
        await(() -> k.applied() == 1, "first");
        src.close();
        closeMe.remove(src);
        await(() -> k.state() == ReplicationSink.State.CONNECTING, "notices");
        // the primary comes back on the same port
        ReplicationSource again = new ReplicationSource(hostA, new ReplicationSource.Settings(port, Set.of(STREAM), 20_000_000L,
                StartPosition.earliest()), System::nanoTime);
        closeMe.add(again);
        publish(false, 1_085_001);
        await(() -> k.applied() == 2, "resumed");
        assertTrue(k.reconnects() >= 1);
        assertEquals(2, encoded(hostC).size(), "no duplicate of the first message");
    }

    @Test
    void unknownStreamIsRejectedAndNotRetried() throws Exception {
        ReplicationSource src = source(Set.of("md.normalised"));
        ReplicationSink k = sink(src, hostC, PositionStore.inMemory());
        await(() -> k.state() == ReplicationSink.State.REJECTED, "gives up, and says why");
        assertTrue(k.rejectReason().contains("not served"));
        assertEquals(1, src.rejected());
        Thread.sleep(300); // well past the retry delay: no second attempt
        assertEquals(1, src.rejected());
    }

    @Test
    void mdClientOnTheReplicaHost() throws Exception {
        ReplicationSource src = source(Set.of(STREAM));
        sink(src, hostC, PositionStore.inMemory());
        publish(true, 1_085_000);
        long cycle = publish(true, 1_085_050);
        hostA.snapshotIndex(STREAM).record(cycle);
        publish(false, 1_085_060);
        await(() -> hostC.snapshotIndex(STREAM).latest() >= 0, "replicated mark");
        List<Long> bids = new ArrayList<>();
        MdClient client = MdClient.builder().transport(hostC).instruments(InstrumentSelector.spot("EURUSD"))
                .onBook((key, label, book) -> bids.add(book.best(Side.BID))).build().start(StartPosition.atLatestSnapshot());
        closeMe.add(client);
        await(() -> {
            client.poll();
            return bids.size() == 2;
        }, "client sees the replicated books");
        assertEquals(List.of(1_085_050L, 1_085_060L), bids);
        assertEquals(0, client.stats().gaps());
    }
}
