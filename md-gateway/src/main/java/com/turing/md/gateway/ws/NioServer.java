package com.turing.md.gateway.ws;

import com.turing.md.gateway.http.HttpException;
import com.turing.md.gateway.http.HttpRequest;
import com.turing.md.gateway.http.HttpResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.net.StandardSocketOptions;
import java.nio.ByteBuffer;
import java.nio.channels.CancelledKeyException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Single threaded NIO HTTP + WebSocket server. Whoever owns it calls {@link #poll} in their loop;
 * every handler callback runs on that thread, so the gateway needs no locks at all.
 *
 * <p>HTTP is one request per connection (Connection: close): the UI is a few static files and the
 * interesting traffic is on the WebSocket. Outbound data is queued per connection; the owner reads
 * {@link Connection#queuedBytes()} to apply back-pressure, and the server aborts a connection whose
 * queue passes the hard limit regardless.
 */
public final class NioServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(NioServer.class);

    /** Callbacks, all on the polling thread. */
    public interface Handler {
        /** Plain HTTP request (not an upgrade). */
        HttpResponse onHttp(HttpRequest request);

        /** Upgrade accepted and 101 queued. */
        void onOpen(Connection c, HttpRequest request);

        void onText(Connection c, String text);

        /** Connection gone, whichever side closed it. Called exactly once per opened connection. */
        void onClose(Connection c, int code, String reason);
    }

    /** Limits; defaults suit a trader UI. */
    public record Limits(int maxMessageBytes, long maxQueuedBytes, long handshakeTimeoutNanos) {
        public static Limits defaults() {
            return new Limits(64 * 1024, 8L * 1024 * 1024, 10_000_000_000L);
        }
    }

    private enum Phase {
        HTTP,
        WEBSOCKET,
        CLOSED
    }

    /** One client socket. Methods may only be called on the polling thread. */
    public final class Connection implements WsFrameDecoder.Listener {
        private final long id;
        private final SocketChannel ch;
        private final SelectionKey key;
        private final SocketAddress remote;
        private final long openedNanos;
        private Phase phase = Phase.HTTP;
        private final HttpRequest request = new HttpRequest();
        private WsFrameDecoder decoder;
        private final ArrayDeque<ByteBuffer> out = new ArrayDeque<>();
        private long queued;
        private boolean closeAfterFlush;
        private boolean closeSent;
        private boolean notified;
        private Object attachment;
        private long bytesIn;
        private long bytesOut;
        private long lastRecvNanos;

        Connection(long id, SocketChannel ch, SelectionKey key, long now) throws IOException {
            this.id = id;
            this.ch = ch;
            this.key = key;
            this.remote = ch.getRemoteAddress();
            this.openedNanos = now;
            this.lastRecvNanos = now;
        }

        public long id() {
            return id;
        }

        public SocketAddress remote() {
            return remote;
        }

        public boolean isOpen() {
            return phase == Phase.WEBSOCKET && !closeSent;
        }

        public long queuedBytes() {
            return queued;
        }

        public long bytesIn() {
            return bytesIn;
        }

        public long bytesOut() {
            return bytesOut;
        }

        public long lastReceivedNanos() {
            return lastRecvNanos;
        }

        @SuppressWarnings("unchecked")
        public <T> T attachment() {
            return (T) attachment;
        }

        public void attach(Object o) {
            attachment = o;
        }

        /** Queues a text message. Silently ignored once closing. */
        public void send(CharSequence text) {
            if (!isOpen()) {
                return;
            }
            enqueue(WsFrames.text(text));
        }

        public void ping(byte[] payload) {
            if (isOpen()) {
                enqueue(WsFrames.frame(WsFrames.OP_PING, payload));
            }
        }

        /** Polite close: close frame, then the socket once it's flushed (or the peer answers). */
        public void close(int code, String reason) {
            if (phase != Phase.WEBSOCKET || closeSent) {
                return;
            }
            closeSent = true;
            enqueue(WsFrames.close(code, reason));
            closeAfterFlush = true;
            notifyClosed(code, reason);
        }

        private void enqueue(ByteBuffer b) {
            out.addLast(b);
            queued += b.remaining();
            if (queued > limits.maxQueuedBytes()) {
                LOG.warn("conn {} {}: {} bytes queued, aborting slow consumer", id, remote, queued);
                abort(WsFrames.CLOSE_POLICY, "too slow");
                return;
            }
            flush();
        }

        private void flush() {
            try {
                while (!out.isEmpty()) {
                    ByteBuffer b = out.peekFirst();
                    int n = ch.write(b);
                    bytesOut += n;
                    queued -= n;
                    totalBytesOut.addAndGet(n);
                    if (b.hasRemaining()) {
                        key.interestOps(key.interestOps() | SelectionKey.OP_WRITE);
                        return;
                    }
                    out.pollFirst();
                }
                if (key.isValid()) {
                    key.interestOps(key.interestOps() & ~SelectionKey.OP_WRITE);
                }
                if (closeAfterFlush) {
                    abort(WsFrames.CLOSE_NORMAL, "");
                }
            } catch (IOException | CancelledKeyException e) {
                abort(WsFrames.CLOSE_GOING_AWAY, "write failed");
            }
        }

        private void onReadable(ByteBuffer buf, long now) {
            int n;
            try {
                n = ch.read(buf);
            } catch (IOException e) {
                abort(WsFrames.CLOSE_GOING_AWAY, "read failed");
                return;
            }
            if (n < 0) {
                abort(WsFrames.CLOSE_GOING_AWAY, "peer closed");
                return;
            }
            bytesIn += n;
            lastRecvNanos = now;
            buf.flip();
            try {
                if (phase == Phase.HTTP) {
                    if (!request.feed(buf)) {
                        return;
                    }
                    onRequest();
                }
                if (phase == Phase.WEBSOCKET && buf.hasRemaining() && !closeSent) {
                    decoder.feed(buf);
                }
            } catch (HttpException e) {
                sendHttpAndClose(HttpResponse.error(e.status(), e.getMessage()));
            } catch (WsProtocolException e) {
                LOG.info("conn {} {}: protocol error {}", id, remote, e.getMessage());
                close(e.closeCode(), e.getMessage());
            } catch (RuntimeException e) {
                LOG.error("conn {} {}: handler failed", id, remote, e);
                if (phase == Phase.WEBSOCKET) {
                    close(WsFrames.CLOSE_INTERNAL, "internal error");
                } else {
                    sendHttpAndClose(HttpResponse.error(500, null));
                }
            } finally {
                buf.clear();
            }
        }

        private void onRequest() {
            if (request.isWebSocketUpgrade()) {
                HttpResponse r = Handshake.accept(request, allowedOrigins);
                phase = Phase.WEBSOCKET;
                decoder = new WsFrameDecoder(limits.maxMessageBytes(), this);
                ByteBuffer b = r.encode();
                out.addLast(b);
                queued += b.remaining();
                flush();
                handler.onOpen(this, request);
                return;
            }
            sendHttpAndClose(handler.onHttp(request));
        }

        private void sendHttpAndClose(HttpResponse r) {
            r.header("Connection", "close");
            ByteBuffer b = r.encode();
            phase = Phase.HTTP;
            out.addLast(b);
            queued += b.remaining();
            closeAfterFlush = true;
            flush();
        }

        // ---- decoder callbacks

        @Override
        public void onText(String text) {
            handler.onText(this, text);
        }

        @Override
        public void onBinary(byte[] data) {
            close(WsFrames.CLOSE_UNSUPPORTED, "binary messages not supported");
        }

        @Override
        public void onPing(byte[] payload) {
            if (isOpen()) {
                enqueue(WsFrames.frame(WsFrames.OP_PONG, payload));
            }
        }

        @Override
        public void onPong(byte[] payload) {
            // liveness only, lastRecvNanos already bumped
        }

        @Override
        public void onClose(int code, String reason) {
            if (!closeSent) {
                // echo the close (1005 can't be sent back, use 1000)
                closeSent = true;
                enqueue(WsFrames.close(code == WsFrames.CLOSE_NO_STATUS ? WsFrames.CLOSE_NORMAL : code, ""));
                closeAfterFlush = true;
                notifyClosed(code, reason);
            } else {
                abort(code, reason); // answer to our close
            }
        }

        private void notifyClosed(int code, String reason) {
            if (!notified && phase == Phase.WEBSOCKET) {
                notified = true;
                try {
                    handler.onClose(this, code, reason);
                } catch (RuntimeException e) {
                    LOG.error("conn {}: onClose handler failed", id, e);
                }
            }
        }

        /** Drop the socket now. */
        void abort(int code, String reason) {
            if (phase == Phase.CLOSED) {
                return;
            }
            notifyClosed(code, reason);
            phase = Phase.CLOSED;
            out.clear();
            queued = 0;
            key.cancel();
            try {
                ch.close();
            } catch (IOException e) {
                // gone anyway
            }
            connections.remove(this);
        }
    }

    private final Handler handler;
    private final Limits limits;
    private final Set<String> allowedOrigins;
    private final Selector selector;
    private final ServerSocketChannel server;
    private final ByteBuffer readBuf = ByteBuffer.allocateDirect(64 * 1024);
    private final List<Connection> connections = new ArrayList<>();
    private final AtomicLong totalBytesOut = new AtomicLong();
    private long nextId;
    private long accepted;

    public NioServer(InetSocketAddress bind, Handler handler, Limits limits, Set<String> allowedOrigins) throws IOException {
        this.handler = handler;
        this.limits = limits;
        this.allowedOrigins = Set.copyOf(allowedOrigins);
        this.selector = Selector.open();
        this.server = ServerSocketChannel.open();
        server.setOption(StandardSocketOptions.SO_REUSEADDR, true);
        server.bind(bind, 128);
        server.configureBlocking(false);
        server.register(selector, SelectionKey.OP_ACCEPT);
    }

    public int port() {
        return server.socket().getLocalPort();
    }

    /**
     * Waits up to {@code timeoutMillis} (0 = don't wait) for socket events and handles them.
     * Returns the number of ready keys processed.
     */
    public int poll(long timeoutMillis, long nowNanos) throws IOException {
        int n = timeoutMillis <= 0 ? selector.selectNow() : selector.select(timeoutMillis);
        if (n > 0) {
            Iterator<SelectionKey> it = selector.selectedKeys().iterator();
            while (it.hasNext()) {
                SelectionKey k = it.next();
                it.remove();
                if (!k.isValid()) {
                    continue;
                }
                try {
                    if (k.isAcceptable()) {
                        accept(nowNanos);
                        continue;
                    }
                    Connection c = (Connection) k.attachment();
                    if (k.isWritable()) {
                        c.flush();
                    }
                    if (k.isValid() && k.isReadable()) {
                        c.onReadable(readBuf, nowNanos);
                    }
                } catch (CancelledKeyException e) {
                    // closed under us
                }
            }
        }
        expireHandshakes(nowNanos);
        return n;
    }

    private void accept(long now) throws IOException {
        SocketChannel ch;
        while ((ch = server.accept()) != null) {
            ch.configureBlocking(false);
            ch.setOption(StandardSocketOptions.TCP_NODELAY, true);
            SelectionKey key = ch.register(selector, SelectionKey.OP_READ);
            Connection c = new Connection(++nextId, ch, key, now);
            key.attach(c);
            connections.add(c);
            accepted++;
        }
    }

    private void expireHandshakes(long now) {
        for (int i = connections.size() - 1; i >= 0; i--) {
            Connection c = connections.get(i);
            if (c.phase == Phase.HTTP && !c.closeAfterFlush && now - c.openedNanos > limits.handshakeTimeoutNanos()) {
                c.abort(WsFrames.CLOSE_GOING_AWAY, "handshake timeout");
            }
        }
    }

    /** Wakes a thread blocked in {@link #poll}. Safe from any thread. */
    public void wakeup() {
        selector.wakeup();
    }

    public int connectionCount() {
        return connections.size();
    }

    public long accepted() {
        return accepted;
    }

    public long bytesOut() {
        return totalBytesOut.get();
    }

    /** Close frames to every WebSocket client, then the sockets. */
    @Override
    public void close() throws IOException {
        for (Connection c : new ArrayList<>(connections)) {
            if (c.isOpen()) {
                c.close(WsFrames.CLOSE_GOING_AWAY, "server shutting down");
            }
            c.abort(WsFrames.CLOSE_GOING_AWAY, "server shutting down");
        }
        server.close();
        selector.close();
    }
}
