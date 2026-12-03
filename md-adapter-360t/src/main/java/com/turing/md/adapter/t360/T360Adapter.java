package com.turing.md.adapter.t360;

import com.turing.md.adapter.AdapterContext;
import com.turing.md.adapter.AdapterHealth;
import com.turing.md.adapter.Secrets;
import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.BookDecoder;
import com.turing.md.adapter.fix.PacedFixMdAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.Group;
import quickfix.Message;
import quickfix.SessionID;
import quickfix.field.PartyID;
import quickfix.field.PartyIDSource;
import quickfix.field.PartyRole;

import java.util.List;

/**
 * 360T market data: subscribe per pair, receive one full amount ladder (35=W) per LP stream.
 * Ladders are QUOTE raw events with the LP name; empty or fully indicative ladders withdraw the
 * stream; a session drop withdraws every live stream at once ({@link LpStreams}).
 *
 * <p>Gap recovery doesn't apply: every ladder is a full replacement, so a lost message is healed
 * by the next one (or the quote expires). RptSeq is not tracked.
 */
public final class T360Adapter extends PacedFixMdAdapter {

    private static final Logger LOG = LoggerFactory.getLogger(T360Adapter.class);
    private static final int NO_PARTY_IDS = 453;

    private final T360Settings settings;
    private final T360Dialect dialect;
    private final LpStreams streams = new LpStreams();
    private long lastQuietReportNanos;

    public T360Adapter(VenueConfig config) {
        this(config, Secrets.system());
    }

    public T360Adapter(VenueConfig config, Secrets secrets) {
        super(config, secrets);
        this.settings = T360Settings.from(config);
        this.dialect = new T360Dialect(settings, new LpDirectory(settings.lpMap(),
                id -> LOG.warn("{}: ladder from unmapped provider '{}' dropped - add it to lpMap", config.name(), id)));
        if (dialect.directory().passThrough()) {
            LOG.warn("{}: lpMap is empty, provider ids are used as LP names as-is", config.name());
        }
    }

    @Override
    protected BookDecoder.Options decoderOptions() {
        return dialect.decoderOptions();
    }

    @Override
    public void start(AdapterContext context) {
        super.start(context);
        decoder().decoder().ladderListener((symbol, lp, live, ts) -> {
            synchronized (streams) {
                streams.onLadder(symbol, lp, live, ts);
            }
        });
        LOG.info("{}: sizes [{}], validity {} ms, firm conditions {}", config().name(), settings.quoteSizes(),
                settings.quoteValidityNanos() / 1_000_000, settings.firmConditions());
    }

    @Override
    protected void customiseRequest(Message request, Subscription subscription) {
        if (settings.sizesTag() > 0 && !settings.quoteSizes().isEmpty()) {
            request.setString(settings.sizesTag(), settings.quoteSizes().format());
        }
        if (settings.providersInRequest()) {
            for (String id : dialect.directory().allVenueIds()) {
                Group g = new Group(NO_PARTY_IDS, PartyID.FIELD, new int[] {PartyID.FIELD, PartyIDSource.FIELD, PartyRole.FIELD});
                g.setString(PartyID.FIELD, id);
                g.setChar(PartyIDSource.FIELD, 'D'); // proprietary / custom code
                g.setInt(PartyRole.FIELD, settings.lpRole());
                request.addGroup(g);
            }
        }
    }

    /** Ladders are full replacements: "recovery" is simply waiting for the next one. */
    @Override
    protected synchronized void requestSnapshot(String symbol) {
        LOG.debug("{}: snapshot request for {} ignored, ladders are full refreshes", config().name(), symbol);
    }

    @Override
    public void onLogout(SessionID id) {
        int n;
        synchronized (streams) {
            n = streams.withdrawAll(context().writer(), context().clock().nanos(), "session down");
        }
        LOG.warn("{}: session down, withdrew {} LP streams", config().name(), n);
        super.onLogout(id);
    }

    @Override
    protected void onTick(long now) {
        if (now - lastQuietReportNanos < settings.quietLpNanos()) {
            return;
        }
        lastQuietReportNanos = now;
        List<LpStreams.Stream> quiet;
        synchronized (streams) {
            quiet = streams.quietFor(now, settings.quietLpNanos());
        }
        for (LpStreams.Stream s : quiet) {
            LOG.warn("{}: {} {} silent for {} ms (no withdrawal received)", config().name(), s.symbol(), s.lp(),
                    (now - s.lastNanos()) / 1_000_000);
        }
    }

    @Override
    public AdapterHealth health() {
        int live;
        synchronized (streams) {
            live = streams.liveCount();
        }
        BookDecoder.Stats st = decoder() == null ? null : decoder().decoder().stats();
        String extra = "liveStreams=" + live + (st == null ? "" : " ladders=" + st.ladders() + " withdrawals=" + st.withdrawals()
                + " unknownLp=" + st.unknownLp() + " indicative=" + st.filtered());
        return healthWith(extra);
    }
}
