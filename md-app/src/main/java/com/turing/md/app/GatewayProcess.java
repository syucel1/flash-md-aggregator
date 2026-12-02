package com.turing.md.app;

import com.turing.md.adapter.Secrets;
import com.turing.md.common.config.ConfigNode;
import com.turing.md.common.time.EpochClock;
import com.turing.md.gateway.Gateway;
import com.turing.md.gateway.GatewayConfig;
import com.turing.md.gateway.session.SourceNames;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.Streams;
import com.turing.md.transport.chronicle.ChronicleConfig;
import com.turing.md.transport.chronicle.ChronicleTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Browser gateway process: reads every engine shard's md.aggregated stream and serves the trader UI.
 * <pre>
 *   md-app gateway --config config/md-aggregator.yaml
 * </pre>
 */
public final class GatewayProcess {

    private static final Logger LOG = LoggerFactory.getLogger(GatewayProcess.class);

    private final AppConfig config;

    public GatewayProcess(AppConfig config) {
        this.config = config;
    }

    public void run() throws Exception {
        ConfigNode root = config.root();
        Secrets secrets = Secrets.system();
        GatewayConfig gw = GatewayConfig.from(root.get("gateway"), root.get("normaliser").get("priceScales"), secrets::lookup);
        List<String> streams = new ArrayList<>();
        for (ConfigNode shard : root.get("engine").get("shards").list()) {
            streams.add(Streams.aggregated(shard.require("id").asInt()));
        }
        if (streams.isEmpty()) {
            streams.add(Streams.aggregated(0));
        }
        CountDownLatch stop = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(stop::countDown, "shutdown"));
        try (MdTransport transport = new ChronicleTransport(ChronicleConfig.daily(config.queues()));
             Gateway gateway = new Gateway(gw, transport, streams, new SourceNames(config.sources().sources()), EpochClock.system())) {
            gateway.start();
            LOG.info("gateway up on port {}, streams {}", gateway.port(), streams);
            while (!stop.await(config.statsIntervalMillis(), TimeUnit.MILLISECONDS)) {
                if (!gateway.isRunning()) {
                    throw new IllegalStateException("gateway loop died", gateway.failure());
                }
                LOG.info("gateway: {}", gateway.core().statsLine());
            }
        }
        LOG.info("gateway stopped");
    }
}
