package com.flash.md.sim;

import com.flash.md.adapter.DefaultAdapterContext;
import com.flash.md.adapter.RawEventWriter;
import com.flash.md.adapter.Subscription;
import com.flash.md.adapter.SubscriptionSet;
import com.flash.md.adapter.SymbolMapper;
import com.flash.md.adapter.VenueConfig;
import com.flash.md.common.time.EpochClock;
import com.flash.md.transport.MdTransport;
import com.flash.md.transport.Streams;
import com.flash.md.transport.chronicle.ChronicleConfig;
import com.flash.md.transport.chronicle.ChronicleTransport;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;

/**
 * Runs the simulator adapter process: connects to a {@link SimVenue} and writes raw.sim.
 *
 * <pre>
 *   java ... com.flash.md.sim.SimAdapterMain --host localhost --port 9878 --queues ./queues --pairs EURUSD,GBPUSD
 * </pre>
 */
public final class SimAdapterMain {

    private SimAdapterMain() {
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> a = Args.parse(args);
        VenueConfig cfg = new VenueConfig(99, "SIM", a.getOrDefault("host", "localhost"), Integer.parseInt(a.getOrDefault("port", "9878")),
                "FLASHMD", "SIMVENUE", 30, Map.of());
        Set<Subscription> subs = new LinkedHashSet<>();
        for (String p : a.getOrDefault("pairs", "EURUSD,GBPUSD,USDJPY").split(",")) {
            subs.add(Subscription.spot(p.trim()));
        }
        try (MdTransport transport = new ChronicleTransport(ChronicleConfig.daily(Path.of(a.getOrDefault("queues", "queues"))));
             SimAdapter adapter = new SimAdapter(cfg)) {
            RawEventWriter writer = new RawEventWriter(cfg.venueId(), transport.publisher(Streams.raw(cfg.name())), EpochClock.system());
            adapter.start(new DefaultAdapterContext(writer, EpochClock.system(), new SymbolMapper("SLASH"), cfg, SubscriptionSet.of(subs)));
            CountDownLatch forever = new CountDownLatch(1);
            Runtime.getRuntime().addShutdownHook(new Thread(forever::countDown));
            forever.await();
        }
    }
}
