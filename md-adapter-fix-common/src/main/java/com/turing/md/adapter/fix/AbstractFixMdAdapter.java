package com.turing.md.adapter.fix;

import com.turing.md.adapter.AdapterContext;
import com.turing.md.adapter.AdapterHealth;
import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.SubscriptionSet;
import com.turing.md.adapter.VenueAdapter;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.common.SourceState;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.schema.raw.RawSessionEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import quickfix.Application;
import quickfix.ConfigError;
import quickfix.DefaultMessageFactory;
import quickfix.FieldNotFound;
import quickfix.MemoryStoreFactory;
import quickfix.Message;
import quickfix.SLF4JLogFactory;
import quickfix.Session;
import quickfix.SessionID;
import quickfix.SessionNotFound;
import quickfix.SessionSettings;
import quickfix.SocketInitiator;
import quickfix.UnsupportedMessageType;
import quickfix.field.MsgType;
import quickfix.field.Text;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Base for FIX 4.4 market data adapters: session lifecycle, subscriptions, W/X decoding via
 * {@link FixBookDecoder}. A venue adapter usually only overrides the hooks for its dialect
 * ({@link #customiseRequest}, {@link #onOtherMessage}).
 *
 * <p>Threading: QuickFIX/J calls {@code fromApp} on its own thread (one per session with the
 * default initiator), which is the adapter's I/O thread. All decoding and raw writes happen there.
 */
public abstract class AbstractFixMdAdapter implements VenueAdapter, Application {

    private static final Logger LOG = LoggerFactory.getLogger(AbstractFixMdAdapter.class);

    private final VenueConfig config;
    private AdapterContext ctx;
    private FixBookDecoder decoder;
    private SocketInitiator initiator;
    private volatile SessionID sessionId;
    private volatile SubscriptionSet subscribed = SubscriptionSet.empty();
    /** "symbol|tenor" -&gt; MDReqID of the running market data stream */
    private final Map<String, String> reqIdByStream = new HashMap<>();
    private final AtomicLong reqIds = new AtomicLong();
    private final AtomicLong messages = new AtomicLong();
    private volatile long lastMessageNanos;
    private volatile SourceState state = SourceState.DOWN;
    private volatile String detail = "not started";

    protected AbstractFixMdAdapter(VenueConfig config) {
        this.config = config;
    }

    @Override
    public int venueId() {
        return config.venueId();
    }

    @Override
    public String venueName() {
        return config.name();
    }

    protected VenueConfig config() {
        return config;
    }

    @Override
    public void start(AdapterContext context) {
        this.ctx = context;
        this.decoder = new FixBookDecoder(context.writer(), this::requestSnapshot, decoderOptions());
        SessionSettings settings = FixSettings.initiator(config);
        try {
            initiator = new SocketInitiator(this, new MemoryStoreFactory(), settings, new SLF4JLogFactory(settings),
                    new DefaultMessageFactory());
            initiator.start();
            detail = "connecting to " + config.host() + ":" + config.port();
            LOG.info("{}: {}", config.name(), detail);
        } catch (ConfigError e) {
            throw new IllegalStateException(config.name() + ": bad FIX settings", e);
        }
    }

    @Override
    public synchronized void onSubscriptionChange(SubscriptionSet desired) {
        SubscriptionSet previous = subscribed;
        subscribed = desired;
        if (sessionId == null) {
            return; // applied on logon
        }
        for (Subscription s : desired.minus(previous)) {
            subscribe(s);
        }
        for (Subscription s : previous.minus(desired)) {
            unsubscribe(s);
        }
    }

    private void subscribe(Subscription s) {
        if (!s.isSpot()) {
            subscribeForward(s);
            return;
        }
        String symbol = ctx.symbols().venueSymbol(s.ccyPair());
        String reqId = config.name() + "-" + reqIds.incrementAndGet();
        reqIdByStream.put(streamKey(symbol, s), reqId);
        Message req = MarketDataRequests.subscribe(reqId, symbol, config.intProperty("marketDepth", 0));
        customiseRequest(req, s);
        send(req);
    }

    private void unsubscribe(Subscription s) {
        if (!s.isSpot()) {
            unsubscribeForward(s);
            return;
        }
        String symbol = ctx.symbols().venueSymbol(s.ccyPair());
        String reqId = reqIdByStream.remove(streamKey(symbol, s));
        if (reqId != null) {
            send(MarketDataRequests.unsubscribe(reqId, symbol));
        }
    }

    private static String streamKey(String symbol, Subscription s) {
        return symbol + "|" + s.tenor();
    }

    /**
     * Forward for one tenor. Default: a market data stream with SettlType (venues that stream
     * forward books like spot ones). Request-for-stream venues override this.
     */
    protected void subscribeForward(Subscription s) {
        String symbol = ctx.symbols().venueSymbol(s.ccyPair());
        String reqId = config.name() + "-" + reqIds.incrementAndGet();
        reqIdByStream.put(streamKey(symbol, s), reqId);
        Message req = MarketDataRequests.subscribeForward(reqId, symbol, TenorCodes.toFixSettlType(s.tenorValue()),
                config.intProperty("marketDepth", 0));
        customiseRequest(req, s);
        send(req);
    }

    protected void unsubscribeForward(Subscription s) {
        String symbol = ctx.symbols().venueSymbol(s.ccyPair());
        String reqId = reqIdByStream.remove(streamKey(symbol, s));
        if (reqId != null) {
            send(MarketDataRequests.unsubscribeForward(reqId, symbol, TenorCodes.toFixSettlType(s.tenorValue())));
        }
    }

    /** What is currently wanted (for dialects that manage forward streams themselves). */
    protected SubscriptionSet subscribed() {
        return subscribed;
    }

    /** Re-request after a gap: unsubscribe + subscribe gives a fresh 35=W on every venue we know of. */
    protected synchronized void requestSnapshot(String symbol) {
        LOG.warn("{}: re-requesting snapshot for {}", config.name(), symbol);
        for (Subscription s : subscribed.spot()) {
            if (ctx.symbols().venueSymbol(s.ccyPair()).equals(symbol)) {
                unsubscribe(s);
                subscribe(s);
            }
        }
    }

    protected void send(Message msg) {
        SessionID id = sessionId;
        if (id == null) {
            LOG.warn("{}: not logged on, dropping {}", config.name(), msg);
            return;
        }
        try {
            Session.sendToTarget(msg, id);
        } catch (SessionNotFound e) {
            LOG.error("{}: session gone", config.name(), e);
        }
    }

    /** How this venue's W/X messages are to be read; venues streaming ladders override. */
    protected BookDecoder.Options decoderOptions() {
        return BookDecoder.Options.book();
    }

    /** Called after every decoded market data message (watchdogs, metrics). */
    protected void onMarketData(Message message, long tsRecv) {
        // hook
    }

    protected FixBookDecoder decoder() {
        return decoder;
    }

    protected AdapterContext context() {
        return ctx;
    }

    protected SessionID sessionId() {
        return sessionId;
    }

    /** Venue dialect hook, e.g. add a custom tag for the stream type. */
    protected void customiseRequest(Message request, Subscription subscription) {
        // default FIX 4.4
    }

    /** Messages other than W/X/Y; default logs and ignores. */
    protected void onOtherMessage(Message message, String msgType) throws FieldNotFound, UnsupportedMessageType {
        LOG.debug("{}: ignoring {}", config.name(), msgType);
    }

    // ------------------------------------------------------------------ quickfix.Application

    @Override
    public void onCreate(SessionID id) {
        LOG.info("{}: session created {}", config.name(), id);
    }

    @Override
    public void onLogon(SessionID id) {
        sessionId = id;
        state = SourceState.UP;
        detail = "logged on";
        ctx.writer().session(RawSessionEvent.Type.LOGON, "", "logged on " + id);
        SubscriptionSet subs = subscribed;
        subscribed = SubscriptionSet.empty();
        onSubscriptionChange(subs.size() > 0 ? subs : ctx.subscriptions());
    }

    @Override
    public void onLogout(SessionID id) {
        sessionId = null;
        state = SourceState.DOWN;
        detail = "logged out";
        reqIdByStream.clear();
        if (decoder != null) {
            decoder.onSessionLost();
        }
        ctx.writer().session(RawSessionEvent.Type.LOGOUT, "", "logged out " + id);
    }

    @Override
    public void toAdmin(Message message, SessionID id) {
        // credentials / custom logon tags go in venue subclasses
    }

    @Override
    public void fromAdmin(Message message, SessionID id) {
        // heartbeats, test requests etc. are handled by QuickFIX/J
    }

    @Override
    public void toApp(Message message, SessionID id) {
        // nothing
    }

    @Override
    public void fromApp(Message message, SessionID id) throws FieldNotFound, UnsupportedMessageType {
        long tsRecv = ctx.clock().nanos();
        lastMessageNanos = tsRecv;
        messages.incrementAndGet();
        String type = message.getHeader().getString(MsgType.FIELD);
        if (decoder.onMessage(message, tsRecv)) {
            onMarketData(message, tsRecv);
            return;
        }
        switch (type) {
            case MsgType.MARKET_DATA_REQUEST_REJECT:
                String text = message.isSetField(Text.FIELD) ? message.getString(Text.FIELD) : "";
                LOG.error("{}: market data request rejected: {}", config.name(), text);
                ctx.writer().session(RawSessionEvent.Type.VENUE_SILENT, "", "MD request rejected: " + text);
                break;
            default:
                onOtherMessage(message, type);
        }
    }

    @Override
    public AdapterHealth health() {
        long gaps = decoder == null ? 0 : decoder.gaps();
        return new AdapterHealth(state, lastMessageNanos, messages.get(), gaps, decoder == null ? 0 : decoder.snapshots(), detail);
    }

    @Override
    public void close() {
        if (initiator != null) {
            initiator.stop();
        }
    }
}
