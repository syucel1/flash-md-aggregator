package com.turing.md.app;

import com.turing.md.engine.EngineConfig;
import com.turing.md.engine.EngineConfigLoader;
import com.turing.md.engine.EngineService;
import com.turing.md.common.time.EpochClock;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.PollLoop;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.chronicle.ChronicleConfig;
import com.turing.md.transport.chronicle.ChronicleTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * md.normalised -&gt; md.aggregated.sN for one shard. On start it replays md.normalised from the
 * beginning of the current queue cycle to rebuild its books (design doc 05 NFR-5), then follows live.
 */
final class EngineProcess {

    private static final Logger LOG = LoggerFactory.getLogger(EngineProcess.class);

    private final AppConfig config;
    private final int shard;

    EngineProcess(AppConfig config, int shard) {
        this.config = config;
        this.shard = shard;
    }

    void run() throws InterruptedException {
        EngineConfig ecfg = EngineConfigLoader.shard(config.root(), shard)
                .wallClock(EpochClock.system())
                .listener(new LoggingEngineListener(config.sources().sources()));
        try (MdTransport transport = new ChronicleTransport(ChronicleConfig.daily(config.queues()));
             EngineService engine = new EngineService(transport, ecfg, config.sources().sources(), StartPosition.earliest())) {
            long replayed = engine.drain();
            LOG.info("engine shard {} rebuilt from {} md.normalised messages, going live", shard, replayed);
            try (PollLoop loop = new PollLoop("engine-s" + shard, engine::doWork, config.idle()).start()) {
                Shutdown.awaitWithStats(loop, config.statsIntervalMillis(), () -> engine.shard().stats().toString(), LOG);
            }
        }
    }
}
