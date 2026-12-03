package com.turing.md.gateway;

import com.turing.md.common.time.EpochClock;
import com.turing.md.gateway.session.SourceNames;
import com.turing.md.gateway.ws.NioServer;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggViews;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.StartPosition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * The gateway process loop: one thread reads md.aggregated.sN into the mirror, runs the NIO
 * server and the conflation tick. Starting from the latest snapshot cycle means a gateway that
 * starts (or restarts) has every book within one snapshot interval, no request path needed.
 */
public final class Gateway implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(Gateway.class);
    private static final int POLL_BATCH = 512;

    private final GatewayCore core;
    private final NioServer server;
    private final List<MdSubscription> subs = new ArrayList<>();
    private final EpochClock clock;
    private volatile boolean running;
    private Thread thread;
    private volatile Throwable failure;

    public Gateway(GatewayConfig config, MdTransport transport, List<String> streams, SourceNames names, EpochClock clock)
            throws IOException {
        this.clock = clock;
        this.core = new GatewayCore(config, names, () -> clock.nanos() / 1_000_000_000L);
        for (String s : streams) {
            subs.add(transport.subscribe(s, (m, pos) -> {
                if (m instanceof AggBook b) {
                    core.onAggregated(b);
                } else if (m instanceof AggViews v) {
                    core.onViews(v);
                }
            }, StartPosition.atLatestSnapshot()));
        }
        this.server = new NioServer(new InetSocketAddress(config.bind(), config.port()), core,
                new NioServer.Limits(64 * 1024, config.hardQueueBytes(), 10_000_000_000L), config.allowedOrigins());
        LOG.info("gateway on {}:{} auth={} streams={}", config.bind(), server.port(),
                config.authRequired() ? "jwt" : "NONE (dev)", streams);
    }

    public int port() {
        return server.port();
    }

    public GatewayCore core() {
        return core;
    }

    /** One iteration; returns work done (0 = idle). */
    public int runOnce(long selectTimeoutMillis) throws IOException {
        int work = 0;
        for (MdSubscription s : subs) {
            work += s.poll(POLL_BATCH);
        }
        long now = clock.nanos();
        core.tick(now);
        work += server.poll(work > 0 ? 0 : selectTimeoutMillis, now);
        return work;
    }

    public Gateway start() {
        running = true;
        thread = new Thread(() -> {
            try {
                while (running) {
                    runOnce(1);
                }
            } catch (Throwable t) {
                failure = t;
                LOG.error("gateway loop died", t);
            }
        }, "md-gateway");
        thread.start();
        return this;
    }

    public boolean isRunning() {
        return running && thread != null && thread.isAlive();
    }

    public Throwable failure() {
        return failure;
    }

    public int connections() {
        return server.connectionCount();
    }

    @Override
    public void close() throws IOException {
        running = false;
        server.wakeup();
        if (thread != null) {
            try {
                thread.join(5_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        server.close();
        for (MdSubscription s : subs) {
            try {
                s.close();
            } catch (Exception e) {
                LOG.warn("closing subscription", e);
            }
        }
    }
}
