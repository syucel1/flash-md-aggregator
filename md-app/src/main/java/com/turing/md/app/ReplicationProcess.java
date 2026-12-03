package com.turing.md.app;

import com.turing.md.replication.PositionStore;
import com.turing.md.replication.ReplicationConfig;
import com.turing.md.replication.ReplicationSink;
import com.turing.md.replication.ReplicationSource;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.chronicle.ChronicleConfig;
import com.turing.md.transport.chronicle.ChronicleTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Cross-host replication of md.* queues (design doc 04 §3, OQ-3):
 * <pre>
 *   md-app replicate --config config/md-aggregator.yaml --role source   # on the primary
 *   md-app replicate --config config/md-aggregator.yaml --role sink     # on the replica / algo host
 * </pre>
 * Until the Chronicle Enterprise question is decided this is how the algo host and the DR host
 * get their copies; it only uses the transport API, so it survives the Aeron move unchanged.
 */
public final class ReplicationProcess {

    private static final Logger LOG = LoggerFactory.getLogger(ReplicationProcess.class);

    private final AppConfig config;
    private final String role;

    public ReplicationProcess(AppConfig config, String role) {
        this.config = config;
        this.role = role;
    }

    public void run() throws Exception {
        CountDownLatch stop = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(stop::countDown, "shutdown"));
        try (MdTransport transport = new ChronicleTransport(ChronicleConfig.daily(config.queues()))) {
            if ("source".equals(role)) {
                try (ReplicationSource src = new ReplicationSource(transport, ReplicationConfig.source(config.root()), System::nanoTime)) {
                    while (!stop.await(config.statsIntervalMillis(), TimeUnit.MILLISECONDS)) {
                        LOG.info("replication source: sinks={} sent={} lag[{}]", src.sessions(), src.messagesSent(), src.lagSummary());
                    }
                }
            } else if ("sink".equals(role)) {
                List<ReplicationSink> sinks = new ArrayList<>();
                try {
                    for (ReplicationConfig.SinkSpec s : ReplicationConfig.sinks(config.root())) {
                        // wall clock: heartbeats carry the source's wall clock, the lag is a difference of the two
                        sinks.add(new ReplicationSink(transport, s.settings(), PositionStore.file(s.positionFile()),
                                () -> System.currentTimeMillis() * 1_000_000L).start());
                    }
                    while (!stop.await(config.statsIntervalMillis(), TimeUnit.MILLISECONDS)) {
                        for (ReplicationSink k : sinks) {
                            LOG.info("replication sink: {} applied={} marks={} reconnects={}", k.state(), k.applied(), k.marks(),
                                    k.reconnects());
                        }
                    }
                } finally {
                    for (ReplicationSink k : sinks) {
                        k.close();
                    }
                }
            } else {
                throw new IllegalArgumentException("--role must be source or sink, got " + role);
            }
        }
    }
}
