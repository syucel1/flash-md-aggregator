package com.turing.md.app;

import com.turing.md.adapter.AdapterHealth;
import com.turing.md.adapter.DefaultAdapterContext;
import com.turing.md.adapter.RawEventWriter;
import com.turing.md.adapter.SubscriptionSet;
import com.turing.md.adapter.SymbolMapper;
import com.turing.md.adapter.VenueAdapter;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.VenueConfigs;
import com.turing.md.common.config.SourcesConfig;
import com.turing.md.common.time.EpochClock;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.Streams;
import com.turing.md.transport.chronicle.ChronicleConfig;
import com.turing.md.transport.chronicle.ChronicleTransport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * One venue adapter as its own process, writing raw.&lt;venue&gt;:
 * <pre>
 *   md-app adapter --config config/md-aggregator.yaml --venue LSEG
 * </pre>
 * The venue block needs {@code connection:} and {@code subscribe:}; everything under
 * {@code adapter:} is handed to the adapter as properties.
 */
public final class AdapterProcess {

    private static final Logger LOG = LoggerFactory.getLogger(AdapterProcess.class);

    private final AppConfig config;
    private final String venueName;
    private final AdapterFactory factory;

    public AdapterProcess(AppConfig config, String venueName, AdapterFactory factory) {
        this.config = config;
        this.venueName = venueName;
        this.factory = factory;
    }

    public void run() throws Exception {
        SourcesConfig.VenueEntry entry = config.sources().venue(venueName);
        VenueConfig venue = VenueConfigs.from(entry.id(), entry.name(), entry.node());
        SymbolMapper symbols = VenueConfigs.symbolMapper(entry.node());
        SubscriptionSet subs = VenueConfigs.subscriptions(entry.node());
        if (subs.size() == 0) {
            LOG.warn("{}: nothing in 'subscribe', the adapter will log on and sit idle", venueName);
        }
        CountDownLatch stop = new CountDownLatch(1);
        Runtime.getRuntime().addShutdownHook(new Thread(stop::countDown, "shutdown"));
        try (MdTransport transport = new ChronicleTransport(ChronicleConfig.daily(config.queues()));
             VenueAdapter adapter = factory.create(venue)) {
            RawEventWriter writer = new RawEventWriter(venue.venueId(), transport.publisher(Streams.raw(venue.name())),
                    EpochClock.system());
            adapter.start(new DefaultAdapterContext(writer, EpochClock.system(), symbols, venue, subs));
            LOG.info("{}: adapter {} started, {} subscriptions, raw stream {}", venueName, adapter.getClass().getSimpleName(),
                    subs.size(), Streams.raw(venue.name()));
            long interval = config.statsIntervalMillis();
            while (!stop.await(interval, TimeUnit.MILLISECONDS)) {
                AdapterHealth h = adapter.health();
                LOG.info("{}: {} msgs={} gaps={} recoveries={} {}", venueName, h.state(), h.messages(), h.gaps(),
                        h.recoveries(), h.detail());
            }
        }
        LOG.info("{}: adapter stopped", venueName);
    }
}
