package com.turing.md.adapter.lseg;

import com.turing.md.adapter.AdapterContext;
import com.turing.md.adapter.AdapterHealth;
import com.turing.md.adapter.Secrets;
import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.SubscriptionSet;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.AbstractFixMdAdapter;
import com.turing.md.adapter.fix.BookDecoder;
import com.turing.md.adapter.fix.MarketDataRequests;
import com.turing.md.adapter.fix.view.QfjFixView;
import com.turing.md.schema.raw.RawSessionEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.FieldNotFound;
import quickfix.Message;
import quickfix.SessionID;
import quickfix.UnsupportedMessageType;
import quickfix.field.AggregatedBook;
import quickfix.field.MDReqID;
import quickfix.field.MsgType;
import quickfix.field.Password;
import quickfix.field.ResetSeqNumFlag;
import quickfix.field.SubscriptionRequestType;
import quickfix.field.Username;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * LSEG Matching market data. Differences from plain FIX 4.4 handled here:
 * <ul>
 *   <li>Logon carries Username (553) / Password (554); the password comes through {@link Secrets}</li>
 *   <li>AggregatedBook (266) selects market by price or by order</li>
 *   <li>Recovery uses a snapshot-only 35=V instead of tearing the stream down</li>
 *   <li>Outbound requests are paced (token bucket) and coalesced per request id</li>
 *   <li>TradingSessionStatus (35=h) is fanned out to every subscribed book</li>
 *   <li>A silence watchdog re-requests books that stopped ticking</li>
 * </ul>
 * Tag numbers and values used for the dialect are the FIX 4.4 standard ones; anything venue
 * specific is still to be confirmed in certification (design OQ-8).
 */
public final class LsegMatchingAdapter extends AbstractFixMdAdapter {

    private static final Logger LOG = LoggerFactory.getLogger(LsegMatchingAdapter.class);
    private static final long TICK_MILLIS = 50;

    private final LsegSettings settings;
    private final Secrets secrets;
    private final Set<String> venueSymbols = ConcurrentHashMap.newKeySet();
    private final AtomicLong snapReqIds = new AtomicLong();
    private RequestPacer<Message> pacer;
    private SilenceWatchdog watchdog;
    private LsegSessionStatus sessionStatus;
    private ScheduledExecutorService timer;
    private volatile long silentRecoveries;

    public LsegMatchingAdapter(VenueConfig config) {
        this(config, Secrets.system());
    }

    public LsegMatchingAdapter(VenueConfig config, Secrets secrets) {
        super(config);
        this.settings = LsegSettings.from(config);
        this.secrets = secrets;
    }

    public LsegSettings settings() {
        return settings;
    }

    @Override
    public void start(AdapterContext context) {
        long now = context.clock().nanos();
        pacer = new RequestPacer<>(new RequestThrottle(settings.requestsPerSecond(), settings.requestBurst(), now),
                settings.pacerCapacity());
        watchdog = new SilenceWatchdog(settings.silenceNanos(), settings.venueSilenceNanos(),
                settings.silenceOverridesNanos(), now);
        sessionStatus = new LsegSessionStatus(context.writer());
        timer = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "lseg-timer-" + config().name());
            t.setDaemon(true);
            return t;
        });
        timer.scheduleWithFixedDelay(this::tick, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS);
        super.start(context);
    }

    @Override
    protected BookDecoder.Options decoderOptions() {
        return BookDecoder.Options.book();
    }

    // ------------------------------------------------------------------ outbound

    /** Everything application level goes through the pacer; the timer drains it. */
    @Override
    protected void send(Message msg) {
        String key;
        try {
            key = msg.getString(MDReqID.FIELD) + ":" + msg.getChar(SubscriptionRequestType.FIELD);
        } catch (FieldNotFound e) {
            key = "other:" + System.identityHashCode(msg);
        }
        if (!pacer.offer(key, msg)) {
            LOG.error("{}: request queue full ({}), dropped {}", config().name(), pacer.pending(), key);
        }
    }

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
        if (!pacer.offer("snap:" + symbol, req)) {
            LOG.error("{}: request queue full, snapshot for {} dropped", config().name(), symbol);
        }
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
    public void toAdmin(Message message, SessionID id) {
        try {
            if (MsgType.LOGON.equals(message.getHeader().getString(MsgType.FIELD))) {
                String usr = secrets.resolve(config(), "username").orElse(null);
                String pwd = secrets.resolve(config(), "password").orElse(null);
                if (usr != null) {
                    message.setField(new Username(usr));
                }
                if (pwd != null) {
                    message.setField(new Password(pwd));
                }
                LOG.info("{}: logon as {} password {}", config().name(), usr, Secrets.mask(pwd));
                if (settings.resetSeqNumOnLogon()) {
                    message.setField(new ResetSeqNumFlag(true));
                }
            }
        } catch (FieldNotFound e) {
            // no MsgType on an admin message: nothing we can add to
        }
    }

    @Override
    public void onLogon(SessionID id) {
        synchronized (watchdog) {
            watchdog.rearmAll(context().clock().nanos());
        }
        super.onLogon(id);
    }

    @Override
    public void onLogout(SessionID id) {
        int dropped = pacer.clear();
        if (dropped > 0) {
            LOG.info("{}: {} queued requests dropped on logout", config().name(), dropped);
        }
        super.onLogout(id);
    }

    // ------------------------------------------------------------------ timer

    private void tick() {
        try {
            long now = context().clock().nanos();
            if (sessionId() == null) {
                return;
            }
            pacer.drain(now, super::send);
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
        } catch (RuntimeException e) {
            LOG.error("{}: timer tick failed", config().name(), e);
        }
    }

    @Override
    public AdapterHealth health() {
        AdapterHealth h = super.health();
        String extra = " pending=" + (pacer == null ? 0 : pacer.pending()) + " silentRecoveries=" + silentRecoveries;
        return new AdapterHealth(h.state(), h.lastMessageNanos(), h.messages(), h.gaps(), h.recoveries(), h.detail() + extra);
    }

    @Override
    public void close() {
        if (timer != null) {
            timer.shutdownNow();
        }
        super.close();
    }
}
