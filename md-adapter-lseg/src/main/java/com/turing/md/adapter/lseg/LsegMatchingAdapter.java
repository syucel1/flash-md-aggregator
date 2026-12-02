package com.turing.md.adapter.lseg;

import com.turing.md.adapter.AdapterContext;
import com.turing.md.adapter.AdapterHealth;
import com.turing.md.adapter.Secrets;
import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.SubscriptionSet;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.BookDecoder;
import com.turing.md.adapter.fix.MarketDataRequests;
import com.turing.md.adapter.fix.PacedFixMdAdapter;
import com.turing.md.adapter.fix.view.QfjFixView;
import com.turing.md.schema.raw.RawSessionEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.FieldNotFound;
import quickfix.Message;
import quickfix.SessionID;
import quickfix.UnsupportedMessageType;
import quickfix.field.AggregatedBook;
import quickfix.field.MsgType;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * LSEG Matching market data. On top of {@link PacedFixMdAdapter} (credentials, request pacing):
 * <ul>
 *   <li>AggregatedBook (266) selects market by price or by order</li>
 *   <li>Recovery uses a snapshot-only 35=V instead of tearing the stream down</li>
 *   <li>TradingSessionStatus (35=h) is fanned out to every subscribed book</li>
 *   <li>A silence watchdog re-requests books that stopped ticking</li>
 * </ul>
 * Tag numbers and values used for the dialect are the FIX 4.4 standard ones; anything venue
 * specific is still to be confirmed in certification (design OQ-8).
 */
public final class LsegMatchingAdapter extends PacedFixMdAdapter {

    private static final Logger LOG = LoggerFactory.getLogger(LsegMatchingAdapter.class);

    private final LsegSettings settings;
    private final Set<String> venueSymbols = ConcurrentHashMap.newKeySet();
    private final AtomicLong snapReqIds = new AtomicLong();
    private final Set<String> warnedForwards = ConcurrentHashMap.newKeySet();
    private SilenceWatchdog watchdog;
    private LsegSessionStatus sessionStatus;
    private volatile long silentRecoveries;

    public LsegMatchingAdapter(VenueConfig config) {
        this(config, Secrets.system());
    }

    public LsegMatchingAdapter(VenueConfig config, Secrets secrets) {
        super(config, secrets);
        this.settings = LsegSettings.from(config);
    }

    public LsegSettings settings() {
        return settings;
    }

    @Override
    protected void beforeStart(AdapterContext context) {
        watchdog = new SilenceWatchdog(settings.silenceNanos(), settings.venueSilenceNanos(),
                settings.silenceOverridesNanos(), context.clock().nanos());
        sessionStatus = new LsegSessionStatus(context.writer());
    }

    @Override
    protected BookDecoder.Options decoderOptions() {
        return BookDecoder.Options.book();
    }

    // ------------------------------------------------------------------ outbound

    @Override
    protected void customiseRequest(Message request, Subscription subscription) {
        request.setField(new AggregatedBook(settings.bookType() == LsegSettings.BookType.MBP));
        String symbol = context().symbols().venueSymbol(subscription.ccyPair());
        if (venueSymbols.add(symbol)) {
            synchronized (watchdog) {
                watchdog.watch(symbol, context().clock().nanos());
            }
        }
    }

    @Override
    public synchronized void onSubscriptionChange(SubscriptionSet desired) {
        super.onSubscriptionChange(desired);
        Set<String> keep = ConcurrentHashMap.newKeySet();
        for (Subscription s : desired.all()) {
            keep.add(context().symbols().venueSymbol(s.ccyPair()));
        }
        for (String s : venueSymbols) {
            if (!keep.contains(s)) {
                venueSymbols.remove(s);
                synchronized (watchdog) {
                    watchdog.unwatch(s);
                }
            }
        }
    }

    /** LSEG Matching is a spot CLOB: forwards live elsewhere (FXall RFS), so say so once per subscription. */
    @Override
    protected void subscribeForward(Subscription s) {
        if (warnedForwards.add(s.toString())) {
            LOG.warn("{}: {} ignored, LSEG Matching has no forward books (subscribe forwards on an RFS venue)",
                    config().name(), s);
        }
    }

    @Override
    protected void unsubscribeForward(Subscription s) {
        warnedForwards.remove(s.toString());
    }

    @Override
    protected synchronized void requestSnapshot(String symbol) {
        if (settings.recovery() == LsegSettings.Recovery.RESUBSCRIBE) {
            super.requestSnapshot(symbol);
            return;
        }
        String reqId = config().name() + "-snap-" + snapReqIds.incrementAndGet();
        Message req = MarketDataRequests.snapshot(reqId, symbol, settings.marketDepth());
        req.setField(new AggregatedBook(settings.bookType() == LsegSettings.BookType.MBP));
        // keyed by symbol so a storm of gaps on one book costs one request
        sendKeyed("snap:" + symbol, req);
    }

    // ------------------------------------------------------------------ inbound

    @Override
    protected void onMarketData(Message message, long tsRecv) {
        synchronized (watchdog) {
            TouchedSymbols.forEach(QfjFixView.of(message), s -> watchdog.onUpdate(s, tsRecv));
        }
    }

    @Override
    protected void onOtherMessage(Message message, String msgType) throws FieldNotFound, UnsupportedMessageType {
        if (MsgType.TRADING_SESSION_STATUS.equals(msgType)) {
            int n = sessionStatus.onTradingSessionStatus(QfjFixView.of(message), venueSymbols, context().clock().nanos());
            LOG.info("{}: trading session status {} -> {} books", config().name(), sessionStatus.lastState(), n);
            return;
        }
        super.onOtherMessage(message, msgType);
    }

    @Override
    public void onLogon(SessionID id) {
        synchronized (watchdog) {
            watchdog.rearmAll(context().clock().nanos());
        }
        super.onLogon(id);
    }

    @Override
    protected void onTick(long now) {
        SilenceWatchdog.Check c;
        synchronized (watchdog) {
            c = watchdog.check(now);
        }
        if (c.venueSilent()) {
            LOG.warn("{}: no market data for {} ms", config().name(), c.venueQuietNanos() / 1_000_000);
            context().writer().session(RawSessionEvent.Type.VENUE_SILENT, "",
                    "no market data for " + c.venueQuietNanos() / 1_000_000 + "ms");
        }
        for (String s : c.silentSymbols()) {
            silentRecoveries++;
            LOG.warn("{}: {} silent, requesting snapshot", config().name(), s);
            requestSnapshot(s);
        }
    }

    @Override
    public AdapterHealth health() {
        return healthWith("silentRecoveries=" + silentRecoveries);
    }
}
