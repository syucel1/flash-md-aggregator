package com.turing.md.app;

import com.turing.md.adapter.DefaultAdapterContext;
import com.turing.md.adapter.RawEventWriter;
import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.SubscriptionSet;
import com.turing.md.adapter.SymbolMapper;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.common.config.ConfigNode;
import com.turing.md.common.config.SourcesConfig;
import com.turing.md.common.time.EpochClock;
import com.turing.md.engine.EngineConfig;
import com.turing.md.engine.EngineConfigLoader;
import com.turing.md.engine.EngineService;
import com.turing.md.gateway.Gateway;
import com.turing.md.gateway.GatewayConfig;
import com.turing.md.gateway.session.SourceNames;
import com.turing.md.normaliser.NormaliserConfigLoader;
import com.turing.md.normaliser.NormaliserService;
import com.turing.md.sim.SimAdapter;
import com.turing.md.sim.SimVenue;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.PollLoop;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;
import com.turing.md.transport.chronicle.ChronicleConfig;
import com.turing.md.transport.chronicle.ChronicleTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Whole pipeline in one JVM for development: simulator venue + its FIX adapter + normaliser +
 * engine shard 0, writing real Chronicle queues, with a console ladder every few seconds.
 * The config needs a venue named SIM (see config/md-aggregator.yaml).
 */
final class DevStack {

    private static final Logger LOG = LoggerFactory.getLogger(DevStack.class);
    private static final int SIM_PORT = 9878;

    private final AppConfig config;
    private final long seed;

    DevStack(AppConfig config, long seed) {
        this.config = config;
        this.seed = seed;
    }

    /** The configured gateway block, but never with auth in the dev stack. */
    private GatewayConfig devGateway() {
        ConfigNode gw = config.root().get("gateway");
        GatewayConfig base = GatewayConfig.from(gw.isMissing() ? ConfigNode.root(Map.of("auth", "none")) : gw,
                config.root().get("normaliser").get("priceScales"), ref -> "devstack-placeholder-not-a-real-secret");
        return base.authRequired() ? base.withSecret(null) : base;
    }

    void run() throws Exception {
        SourcesConfig.VenueEntry sim = config.sources().venue("SIM");
        VenueConfig venueSide = new VenueConfig(sim.id(), "SIM", "0.0.0.0", SIM_PORT, "SIMVENUE", "TURINGMD", 30, Map.of());
        VenueConfig clientSide = new VenueConfig(sim.id(), "SIM", "localhost", SIM_PORT, "TURINGMD", "SIMVENUE", 30, Map.of());
        EngineConfig ecfg = EngineConfigLoader.shard(config.root(), 0).wallClock(EpochClock.system())
                .listener(new LoggingEngineListener(config.sources().sources()));
        Set<Subscription> subs = new LinkedHashSet<>();
        for (String p : config.root().get("devstack").get("pairs").asStringList()) {
            subs.add(Subscription.spot(p));
        }
        if (subs.isEmpty()) {
            subs.add(Subscription.spot("EURUSD"));
        }
        // forwards from the sim: devstack.forwardTenors x the same pairs (empty = spot only)
        TenorSet tenors = TenorSet.parse(config.root().get("devstack").get("forwardTenors").asString(""));
        for (Subscription spot : new ArrayList<>(subs)) {
            for (Tenor t : tenors.tenors()) {
                subs.add(new Subscription(spot.ccyPair(), t.code()));
            }
        }
        try (MdTransport transport = new ChronicleTransport(ChronicleConfig.daily(config.queues()));
             SimVenue venue = new SimVenue(venueSide, seed, 0);
             SimAdapter adapter = new SimAdapter(clientSide)) {
            venue.start(config.root().get("devstack").get("intervalMicros").asLong(2_000));
            RawEventWriter writer = new RawEventWriter(sim.id(), transport.publisher(Streams.raw("SIM")), EpochClock.system());
            adapter.start(new DefaultAdapterContext(writer, EpochClock.system(), new SymbolMapper("SLASH"), clientSide, SubscriptionSet.of(subs)));
            try (NormaliserService norm = new NormaliserService(transport, NormaliserConfigLoader.load(config.root(), config.sources()),
                         List.of("SIM"), EpochClock.system(), StartPosition.latest());
                 EngineService engine = new EngineService(transport, ecfg, config.sources().sources(), StartPosition.latest());
                 ConsoleLadder ladder = new ConsoleLadder(transport, Streams.aggregated(0), config.sources().sources());
                 PollLoop n = new PollLoop("normaliser", norm::doWork, config.idle()).start();
                 PollLoop e = new PollLoop("engine-s0", engine::doWork, config.idle()).start();
                 PollLoop c = new PollLoop("console", ladder::doWork, config.idle()).start();
                 Gateway gateway = new Gateway(devGateway(), transport, List.of(Streams.aggregated(0)),
                         new SourceNames(config.sources().sources()), EpochClock.system()).start()) {
                LOG.info("devstack up: sim on {}, queues in {}, trader view on http://localhost:{}/", SIM_PORT, config.queues(),
                        gateway.port());
                Shutdown.awaitWithStats(e, config.statsIntervalMillis(), ladder::render, LOG);
            }
        }
    }
}
