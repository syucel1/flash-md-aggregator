package com.turing.md.replication;

import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessagePool;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.SnapshotIndex;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.function.LongSupplier;

/**
 * Pulls one stream from a {@link ReplicationSource} on another host and republishes it into the
 * local transport under the same name, so local consumers (a DR engine, md-client on the algo
 * host) can't tell a replica from the original - apart from positions, which are local.
 *
 * <p>Snapshot cycle marks are translated: the source says "a cycle starts at source position P",
 * the sink records the local position it published P at into the local snapshot index. For that
 * it remembers the last {@value #RING} (source, local) position pairs.
 *
 * <p>Reconnects with doubling backoff (capped) and resumes after the last applied position from
 * the {@link PositionStore}. A source silent for longer than {@code deadAfterNanos} (no data and
 * no heartbeat) is treated as gone.
 */
public final class ReplicationSink implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ReplicationSink.class);
    private static final int RING = 1 << 16;

    /** Settings. */
    public record Settings(String host, int port, String stream, int saveEvery, long deadAfterNanos, long retryNanos,
                           long maxRetryNanos) {
        public Settings {
            if (saveEvery < 1 || deadAfterNanos <= 0 || retryNanos <= 0 || maxRetryNanos < retryNanos) {
                throw new IllegalArgumentException("bad replication sink settings");
            }
        }

        public static Settings of(String host, int port, String stream) {
            return new Settings(host, port, stream, 100, 5_000_000_000L, 200_000_000L, 10_000_000_000L);
        }
    }

    /** Connection state, for health. */
    public enum State {
        CONNECTING,
        STREAMING,
        REJECTED,
        CLOSED
    }

    private final Settings settings;
    private final MdPublisher publisher;
    private final SnapshotIndex localIndex;
    private final PositionStore store;
    private final LongSupplier epochNanos;
    private final long[] ringSource = new long[RING];
    private final long[] ringLocal = new long[RING];
    private long ringNext;
    private final ByteArrayBuffer in = new ByteArrayBuffer(4096);
    private final MessagePool pool = new MessagePool();
    private byte[] payload = new byte[4096];
    private volatile State state = State.CONNECTING;
    private volatile long lastApplied;
    private volatile long applied;
    private volatile long marks;
    private volatile long reconnects;
    private volatile long lastHeardNanos;
    private volatile long sourceLagNanos = -1;
    private volatile String rejectReason = "";
    private volatile boolean running = true;
    private Thread thread;
    private volatile Socket socket;

    public ReplicationSink(MdTransport local, Settings settings, PositionStore store, LongSupplier epochNanos) {
        this.settings = settings;
        this.publisher = local.publisher(settings.stream());
        this.localIndex = local.snapshotIndex(settings.stream());
        this.store = store;
        this.epochNanos = epochNanos;
        this.lastApplied = store.load();
    }

    public ReplicationSink start() {
        thread = new Thread(this::loop, "repl-sink-" + settings.stream());
        thread.setDaemon(true);
        thread.start();
        return this;
    }

    private void loop() {
        long backoff = settings.retryNanos();
        while (running) {
            state = State.CONNECTING;
            try (Socket s = new Socket()) {
                socket = s;
                s.connect(new InetSocketAddress(settings.host(), settings.port()), 5_000);
                s.setTcpNoDelay(true);
                s.setSoTimeout((int) Math.max(1, settings.deadAfterNanos() / 1_000_000));
                if (session(s)) {
                    backoff = settings.retryNanos();
                }
                if (state == State.REJECTED) {
                    return; // configuration problem: retrying won't help
                }
            } catch (SocketTimeoutException e) {
                LOG.warn("{}: source silent for {} ms, reconnecting", settings.stream(), settings.deadAfterNanos() / 1_000_000);
            } catch (IOException e) {
                if (running) {
                    LOG.info("{}: replication connection to {}:{} failed: {}", settings.stream(), settings.host(), settings.port(),
                            e.getMessage());
                }
            } finally {
                store.save(lastApplied);
            }
            if (!running) {
                break;
            }
            reconnects++;
            sleepNanos(backoff);
            backoff = Math.min(settings.maxRetryNanos(), backoff * 2);
        }
        state = State.CLOSED;
    }

    /** @return true if the session got as far as streaming */
    private boolean session(Socket s) throws IOException {
        DataInputStream din = new DataInputStream(new BufferedInputStream(s.getInputStream(), 64 * 1024));
        DataOutputStream dout = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
        Frames.hello(dout, settings.stream(), lastApplied);
        dout.flush();
        Frames.Header h = Frames.readHeader(din);
        if (h.type() == Frames.REJECT) {
            rejectReason = Frames.readString(din);
            state = State.REJECTED;
            LOG.error("{}: source rejected replication: {}", settings.stream(), rejectReason);
            return false;
        }
        if (h.type() != Frames.WELCOME) {
            throw new IOException("expected WELCOME, got " + h.type());
        }
        din.readUnsignedShort();
        state = State.STREAMING;
        LOG.info("{}: replicating from {}:{} after {}", settings.stream(), settings.host(), settings.port(), lastApplied);
        int sinceSave = 0;
        while (running) {
            h = Frames.readHeader(din);
            lastHeardNanos = epochNanos.getAsLong();
            switch (h.type()) {
                case Frames.DATA:
                    onData(din, h.length());
                    if (++sinceSave >= settings.saveEvery()) {
                        store.save(lastApplied);
                        Frames.ack(dout, lastApplied);
                        dout.flush();
                        sinceSave = 0;
                    }
                    break;
                case Frames.MARK:
                    onMark(din.readLong());
                    break;
                case Frames.HEARTBEAT:
                    din.readLong();
                    sourceLagNanos = Math.max(0, lastHeardNanos - din.readLong());
                    store.save(lastApplied);
                    Frames.ack(dout, lastApplied);
                    dout.flush();
                    sinceSave = 0;
                    break;
                default:
                    din.skipNBytes(h.length());
            }
        }
        return true;
    }

    private void onData(DataInputStream din, int length) throws IOException {
        long sourcePos = din.readLong();
        int typeId = din.readUnsignedShort();
        int n = length - 10;
        if (payload.length < n) {
            payload = new byte[Math.max(n, payload.length * 2)];
        }
        din.readFully(payload, 0, n);
        if (sourcePos <= lastApplied) {
            return; // overlap after a reconnect
        }
        MdMessage m = pool.instance(typeId); // reused per type, decode overwrites every field
        in.clear();
        in.writeBytes(payload, 0, n);
        m.decode(in);
        long local = publisher.publish(m);
        int slot = (int) (ringNext++ & (RING - 1));
        ringSource[slot] = sourcePos;
        ringLocal[slot] = local;
        lastApplied = sourcePos;
        applied++;
    }

    private void onMark(long sourcePos) {
        long from = Math.max(0, ringNext - RING);
        for (long i = ringNext - 1; i >= from; i--) {
            int slot = (int) (i & (RING - 1));
            if (ringSource[slot] == sourcePos) {
                localIndex.record(ringLocal[slot]);
                marks++;
                return;
            }
            if (ringSource[slot] < sourcePos) {
                break;
            }
        }
        LOG.debug("{}: snapshot mark {} not in the recent window, ignored", settings.stream(), sourcePos);
    }

    private static void sleepNanos(long n) {
        try {
            Thread.sleep(n / 1_000_000, (int) (n % 1_000_000));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public State state() {
        return state;
    }

    public long lastApplied() {
        return lastApplied;
    }

    public long applied() {
        return applied;
    }

    public long marks() {
        return marks;
    }

    public long reconnects() {
        return reconnects;
    }

    /** Wall clock difference between the source's last heartbeat and our receiving it (incl. clock skew), -1 if unknown. */
    public long sourceLagNanos() {
        return sourceLagNanos;
    }

    public String rejectReason() {
        return rejectReason;
    }

    @Override
    public void close() {
        running = false;
        Socket s = socket;
        if (s != null) {
            try {
                s.close();
            } catch (IOException e) {
                // closing anyway
            }
        }
        if (thread != null) {
            try {
                thread.join(2_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        store.save(lastApplied);
        try {
            publisher.close();
        } catch (Exception e) {
            LOG.warn("{}: closing publisher", settings.stream(), e);
        }
    }
}
