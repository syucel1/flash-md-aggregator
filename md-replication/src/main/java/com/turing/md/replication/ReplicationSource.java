package com.turing.md.replication;

import com.turing.md.schema.MdMessage;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.SnapshotIndex;
import com.turing.md.transport.StartPosition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Serves md.* streams of this host to replication sinks on other hosts (design doc 04 §3: host C
 * keeps replicas of md.normalised and md.aggregated.*). One thread per connected sink stream: it
 * tails the local stream from where the sink says it is and writes frames; when nothing is new it
 * sends heartbeats so the sink can tell "quiet" from "dead".
 *
 * <p>Plain blocking sockets on purpose: a replicator is throughput bound, not latency bound, and
 * a thread per (sink, stream) is a handful of threads.
 */
public final class ReplicationSource implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ReplicationSource.class);
    private static final int BATCH = 512;

    /** Settings. */
    public record Settings(int port, Set<String> streams, long heartbeatNanos, StartPosition defaultStart) {
        public Settings {
            streams = Set.copyOf(streams);
            if (heartbeatNanos <= 0) {
                throw new IllegalArgumentException("heartbeat must be > 0");
            }
        }
    }

    private final MdTransport transport;
    private final Settings settings;
    private final LongSupplier epochNanos;
    private final ServerSocket server;
    private final List<Session> sessions = new CopyOnWriteArrayList<>();
    private final Thread acceptor;
    private final AtomicLong messagesSent = new AtomicLong();
    private final AtomicLong rejected = new AtomicLong();
    private volatile boolean running = true;

    public ReplicationSource(MdTransport transport, Settings settings, LongSupplier epochNanos) throws IOException {
        this.transport = transport;
        this.settings = settings;
        this.epochNanos = epochNanos;
        this.server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(settings.port()));
        this.acceptor = new Thread(this::acceptLoop, "repl-accept");
        acceptor.setDaemon(true);
        acceptor.start();
        LOG.info("replication source on port {} serving {}", port(), settings.streams());
    }

    public int port() {
        return server.getLocalPort();
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = server.accept();
                s.setTcpNoDelay(true);
                Session session = new Session(s);
                sessions.add(session);
                Thread t = new Thread(session, "repl-src-" + s.getRemoteSocketAddress());
                t.setDaemon(true);
                t.start();
            } catch (IOException e) {
                if (running) {
                    LOG.warn("accept failed", e);
                }
            }
        }
    }

    /** One sink connection, one stream. */
    private final class Session implements Runnable {
        private final Socket socket;
        private volatile String stream = "?";
        private volatile long lastSent = -1;
        private volatile long lastAcked = -1;

        Session(Socket socket) {
            this.socket = socket;
        }

        @Override
        public void run() {
            try (Socket s = socket;
                 DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
                 DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream(), 64 * 1024))) {
                Frames.Header h = Frames.readHeader(in);
                if (h.type() != Frames.HELLO) {
                    throw new IOException("expected HELLO, got " + h.type());
                }
                int version = in.readUnsignedShort();
                stream = Frames.readString(in);
                long resumeAfter = in.readLong();
                if (version != Frames.VERSION || !settings.streams().contains(stream)) {
                    rejected.incrementAndGet();
                    Frames.reject(out, version != Frames.VERSION ? "protocol version " + version + " not supported"
                            : "stream " + stream + " not served here");
                    out.flush();
                    LOG.warn("rejected sink {} for {} (v{})", s.getRemoteSocketAddress(), stream, version);
                    return;
                }
                Frames.welcome(out);
                out.flush();
                LOG.info("sink {} replicating {} after position {}", s.getRemoteSocketAddress(), stream, resumeAfter);
                serve(in, out, resumeAfter);
            } catch (SocketException e) {
                LOG.info("sink for {} disconnected: {}", stream, e.getMessage());
            } catch (IOException e) {
                LOG.warn("replication session for {} failed", stream, e);
            } finally {
                sessions.remove(this);
            }
        }

        private void serve(DataInputStream in, DataOutputStream out, long resumeAfter) throws IOException {
            ByteArrayBuffer buf = new ByteArrayBuffer(4096);
            StartPosition from = resumeAfter >= 0 ? StartPosition.at(resumeAfter) : settings.defaultStart();
            SnapshotIndex index = transport.snapshotIndex(stream);
            long markedUpTo = -1;
            long lastBeat = epochNanos.getAsLong();
            try (MdSubscription sub = transport.subscribe(stream, (MdMessage m, long pos) -> {
                if (pos <= resumeAfter) {
                    return; // AtPosition is inclusive: the sink already has this one
                }
                buf.clear();
                m.encode(buf);
                try {
                    Frames.data(out, pos, m.typeId(), buf.array(), buf.writePosition());
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
                lastSent = pos;
                messagesSent.incrementAndGet();
            }, from)) {
                while (running && !socket.isClosed()) {
                    int n;
                    try {
                        n = sub.poll(BATCH);
                    } catch (UncheckedIOException e) {
                        throw e.getCause();
                    }
                    // snapshot cycle marks: once the sink has the message at that position
                    long snap = index.latest();
                    if (snap > markedUpTo && snap <= lastSent) {
                        Frames.mark(out, snap);
                        markedUpTo = snap;
                    }
                    long now = epochNanos.getAsLong();
                    if (n == 0 && now - lastBeat >= settings.heartbeatNanos()) {
                        Frames.heartbeat(out, lastSent, now);
                        lastBeat = now;
                    }
                    out.flush();
                    readAcks(in);
                    if (n == 0) {
                        pause();
                    }
                }
            }
        }

        private void readAcks(DataInputStream in) throws IOException {
            while (in.available() >= 5) {
                Frames.Header h = Frames.readHeader(in);
                if (h.type() == Frames.ACK) {
                    lastAcked = in.readLong();
                } else {
                    in.skipNBytes(h.length());
                }
            }
        }

        private void pause() {
            try {
                Thread.sleep(1);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        long lag() {
            return lastAcked < 0 ? -1 : Math.max(0, lastSent - lastAcked);
        }
    }

    public int sessions() {
        return sessions.size();
    }

    public long messagesSent() {
        return messagesSent.get();
    }

    public long rejected() {
        return rejected.get();
    }

    /** Positions between sent and acknowledged, per connected sink (stream=lag), for health. */
    public String lagSummary() {
        StringBuilder sb = new StringBuilder();
        for (Session s : sessions) {
            sb.append(s.stream).append('=').append(s.lag()).append(' ');
        }
        return sb.toString().trim();
    }

    @Override
    public void close() {
        running = false;
        try {
            server.close();
        } catch (IOException e) {
            // closing anyway
        }
        for (Session s : sessions) {
            try {
                s.socket.close();
            } catch (IOException e) {
                // closing anyway
            }
        }
    }
}
