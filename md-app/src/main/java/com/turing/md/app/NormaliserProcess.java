package com.turing.md.app;

import com.turing.md.common.config.SourcesConfig;
import com.turing.md.common.time.EpochClock;
import com.turing.md.normaliser.NormaliserConfig;
import com.turing.md.normaliser.NormaliserConfigLoader;
import com.turing.md.normaliser.NormaliserService;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.PollLoop;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.chronicle.ChronicleConfig;
import com.turing.md.transport.chronicle.ChronicleTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/** raw.* -&gt; md.normalised, one thread. */
final class NormaliserProcess {

    private static final Logger LOG = LoggerFactory.getLogger(NormaliserProcess.class);

    private final AppConfig config;

    NormaliserProcess(AppConfig config) {
        this.config = config;
    }

    void run() throws InterruptedException {
        NormaliserConfig ncfg = NormaliserConfigLoader.load(config.root(), config.sources());
        List<String> venues = new ArrayList<>();
        for (SourcesConfig.VenueEntry v : config.sources().venueEntries()) {
            venues.add(v.name());
        }
        try (MdTransport transport = new ChronicleTransport(ChronicleConfig.daily(config.queues()));
             // restart semantics: we re-read raw from where md.normalised left off in a later phase;
             // for now a restarted normaliser starts at the live end of each raw stream
             NormaliserService service = new NormaliserService(transport, ncfg, venues, EpochClock.system(), StartPosition.latest());
             PollLoop loop = new PollLoop("normaliser", service::doWork, config.idle()).start()) {
            LOG.info("normaliser running: venues {} queues {}", venues, config.queues());
            Shutdown.awaitWithStats(loop, config.statsIntervalMillis(), () -> service.normaliser().stats().toString(), LOG);
        }
    }
}
