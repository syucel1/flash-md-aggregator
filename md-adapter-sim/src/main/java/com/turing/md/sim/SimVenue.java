package com.turing.md.sim;

import com.turing.md.adapter.VenueConfig;
import com.turing.md.common.CcyPair;
import com.turing.md.common.Dates;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.calendar.ValueDateCalculator;
import com.turing.md.adapter.fix.FixBookDecoder;
import com.turing.md.adapter.fix.FixSettings;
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
import quickfix.SocketAcceptor;
import quickfix.field.MDEntryPx;
import quickfix.field.MDEntrySize;
import quickfix.field.MDEntryType;
import quickfix.field.MDReqID;
import quickfix.field.MDUpdateAction;
import quickfix.field.MsgType;
import quickfix.field.NoRelatedSym;
import quickfix.field.RptSeq;
import quickfix.field.SettlDate;
import quickfix.field.SettlType;
import quickfix.field.SubscriptionRequestType;
import quickfix.field.Symbol;
import quickfix.fix44.MarketDataIncrementalRefresh;
import quickfix.fix44.MarketDataRequest;
import quickfix.fix44.MarketDataSnapshotFullRefresh;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * FIX 4.4 acceptor that quotes {@link SyntheticBook}s.
 *
 * <p>Behaves like a typical CLOB venue: 35=V subscribes (snapshot + incrementals), the first
 * response is a 35=W, then 35=X incrementals with a per-symbol RptSeq. For testing the adapter's
 * recovery path it can skip a RptSeq every {@code gapEvery} updates.
 *
 * <p>Forwards: a 35=V with SettlType (63) on the symbol is a forward stream. Those get a full
 * refresh 35=W every {@link #FORWARD_EVERY_TICKS} ticks: the spot book shifted by
 * {@link SimForwardCurve} points, SettlType echoed and SettlDate (64) set to the value date the
 * venue computes (so the normaliser's date check has something to check).
 */
public final class SimVenue implements Application, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(SimVenue.class);
    private static final long[] SIZES = {1_000_000, 2_000_000, 3_000_000, 5_000_000, 10_000_000};
    static final int FORWARD_EVERY_TICKS = 50;
    private static final int FORWARD_DEPTH = 5;

    private final VenueConfig config;
    private final Map<String, SimInstrument> instruments = new ConcurrentHashMap<>();
    private final Map<String, Quote> quotes = new ConcurrentHashMap<>();
    private final Map<String, Stream> streams = new ConcurrentHashMap<>();
    private final ScheduledExecutorService ticker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sim-ticker");
        t.setDaemon(true);
        return t;
    });
    private final long seed;
    private final int gapEvery;
    private SocketAcceptor acceptor;

    /**
     * Book + RptSeq per symbol. Lives as long as the venue, independent of who is subscribed, so a
     * client that re-subscribes after a gap sees the book where it is now, like on a real venue.
     */
    private static final class Quote {
        final SimInstrument instrument;
        final SyntheticBook book;
        int rptSeq;
        long updates;

        Quote(SimInstrument instrument, SyntheticBook book) {
            this.instrument = instrument;
            this.book = book;
        }
    }

    /** One client subscription. */
    private record Stream(Quote quote, SessionID session, String reqId) {
    }

    /** One client forward subscription: symbol + tenor, refreshed in full. */
    private record ForwardStream(Quote quote, SessionID session, String reqId, String settlType, Tenor tenor) {
    }

    private final Map<String, ForwardStream> forwardStreams = new ConcurrentHashMap<>();
    private final SimForwardCurve curve = SimForwardCurve.defaults();
    private final ValueDateCalculator valueDates = new ValueDateCalculator(HolidayCalendars.bundled());
    private final TradeDateClock tradeDateClock = new TradeDateClock();
    private long ticks;

    public SimVenue(VenueConfig config, long seed, int gapEvery) {
        this.config = config;
        this.seed = seed;
        this.gapEvery = gapEvery;
        for (SimInstrument i : new SimInstrument[] {SimInstrument.eurusd(), SimInstrument.gbpusd(), SimInstrument.usdjpy()}) {
            instruments.put(i.symbol(), i);
        }
    }

    public SimVenue addInstrument(SimInstrument i) {
        instruments.put(i.symbol(), i);
        return this;
    }

    public void start(long updateIntervalMicros) throws ConfigError {
        SessionSettings settings = FixSettings.acceptor(config);
        acceptor = new SocketAcceptor(this, new MemoryStoreFactory(), settings, new SLF4JLogFactory(settings), new DefaultMessageFactory());
        acceptor.start();
        ticker.scheduleAtFixedRate(this::tick, updateIntervalMicros, updateIntervalMicros, TimeUnit.MICROSECONDS);
        LOG.info("sim venue listening on {} ({} instruments, seed {}, gapEvery {})", config.port(), instruments.size(), seed, gapEvery);
    }

    private void tick() {
        try {
            if (++ticks % FORWARD_EVERY_TICKS == 0) {
                for (ForwardStream f : forwardStreams.values()) {
                    synchronized (f.quote()) {
                        publishForward(f);
                    }
                }
            }
            for (Quote q : quotes.values()) {
                synchronized (q) {
                    MarketDataIncrementalRefresh inc = null;
                    for (Stream s : streams.values()) {
                        if (s.quote() == q) {
                            if (inc == null) {
                                inc = step(q);
                            }
                            inc.set(new MDReqID(s.reqId()));
                            send(inc, s.session());
                        }
                    }
                }
            }
        } catch (RuntimeException e) {
            LOG.error("tick failed", e);
        }
    }

    private MarketDataIncrementalRefresh step(Quote q) {
        SyntheticBook.Change[] changes = q.book.step();
        MarketDataIncrementalRefresh inc = new MarketDataIncrementalRefresh();
        MarketDataIncrementalRefresh.NoMDEntries g = new MarketDataIncrementalRefresh.NoMDEntries();
        for (SyntheticBook.Change c : changes) {
            q.rptSeq++;
            q.updates++;
            if (gapEvery > 0 && q.updates % gapEvery == 0) {
                q.rptSeq++; // skip one on purpose to exercise the adapter's recovery
            }
            g.clear();
            g.set(new MDUpdateAction(c.action()));
            g.set(new MDEntryType(c.side() == 0 ? FixBookDecoder.ENTRY_BID : FixBookDecoder.ENTRY_OFFER));
            g.set(new Symbol(q.instrument.symbol()));
            g.set(new MDEntryPx(q.instrument.price(c.priceTicks())));
            if (c.action() != SyntheticBook.Change.DELETE) {
                g.set(new MDEntrySize(BigDecimal.valueOf(c.size())));
            }
            g.set(new RptSeq(q.rptSeq));
            inc.addGroup(g);
        }
        return inc;
    }

    private void publishSnapshot(Stream s) {
        Quote q = s.quote();
        MarketDataSnapshotFullRefresh snap = new MarketDataSnapshotFullRefresh();
        snap.set(new MDReqID(s.reqId()));
        snap.set(new Symbol(q.instrument.symbol()));
        MarketDataSnapshotFullRefresh.NoMDEntries g = new MarketDataSnapshotFullRefresh.NoMDEntries();
        SyntheticBook b = q.book;
        for (int i = 0; i < b.depth(); i++) {
            addLevel(snap, g, FixBookDecoder.ENTRY_BID, q.instrument.price(b.bidPrice(i)), b.bidSize(i));
            addLevel(snap, g, FixBookDecoder.ENTRY_OFFER, q.instrument.price(b.askPrice(i)), b.askSize(i));
        }
        // FIX 4.4 has no RptSeq on 35=W entries; the adapter learns the sequence from the next 35=X
        send(snap, s.session());
    }

    private void publishForward(ForwardStream f) {
        Quote q = f.quote();
        int pair = CcyPair.parse(q.instrument.symbol());
        int tradeDate = tradeDateClock.tradeDate(System.currentTimeMillis() * 1_000_000L);
        int spot = valueDates.spotDate(pair, tradeDate);
        int valueDate = valueDates.valueDate(pair, tradeDate, f.tenor());
        SimForwardCurve.Points pts = curve.points(q.instrument.symbol(),
                (int) (Dates.toEpochDay(valueDate) - Dates.toEpochDay(spot)));
        MarketDataSnapshotFullRefresh snap = new MarketDataSnapshotFullRefresh();
        snap.set(new MDReqID(f.reqId()));
        snap.set(new Symbol(q.instrument.symbol()));
        snap.setString(SettlType.FIELD, f.settlType());
        snap.setString(SettlDate.FIELD, Integer.toString(valueDate));
        MarketDataSnapshotFullRefresh.NoMDEntries g = new MarketDataSnapshotFullRefresh.NoMDEntries();
        SyntheticBook b = q.book;
        for (int i = 0; i < Math.min(FORWARD_DEPTH, b.depth()); i++) {
            addLevel(snap, g, FixBookDecoder.ENTRY_BID, q.instrument.price(b.bidPrice(i) + pts.bidTicks()), b.bidSize(i));
            addLevel(snap, g, FixBookDecoder.ENTRY_OFFER, q.instrument.price(b.askPrice(i) + pts.askTicks()), b.askSize(i));
        }
        send(snap, f.session());
    }

    private static void addLevel(MarketDataSnapshotFullRefresh snap, MarketDataSnapshotFullRefresh.NoMDEntries g, char type,
                                 BigDecimal px, long size) {
        g.clear();
        g.set(new MDEntryType(type));
        g.set(new MDEntryPx(px));
        g.set(new MDEntrySize(BigDecimal.valueOf(size)));
        snap.addGroup(g);
    }

    private void send(Message m, SessionID id) {
        try {
            Session.sendToTarget(m, id);
        } catch (SessionNotFound e) {
            LOG.debug("session {} gone, dropping stream", id);
            streams.values().removeIf(s -> s.session().equals(id));
            forwardStreams.values().removeIf(s -> s.session().equals(id));
        }
    }

    private void onMarketDataRequest(Message msg, SessionID id) throws FieldNotFound {
        String reqId = msg.getString(MDReqID.FIELD);
        char type = msg.getChar(SubscriptionRequestType.FIELD);
        int n = msg.getInt(NoRelatedSym.FIELD);
        MarketDataRequest.NoRelatedSym g = new MarketDataRequest.NoRelatedSym();
        for (int i = 1; i <= n; i++) {
            msg.getGroup(i, g);
            String symbol = g.getString(Symbol.FIELD);
            String settlType = g.isSetField(SettlType.FIELD) ? g.getString(SettlType.FIELD) : "0";
            if (!"0".equals(settlType)) {
                onForwardRequest(id, reqId, type, symbol, settlType);
                continue;
            }
            String key = id + "|" + symbol;
            if (type == '2') {
                streams.remove(key);
                continue;
            }
            SimInstrument inst = instruments.get(symbol);
            if (inst == null) {
                LOG.warn("unknown symbol {} requested", symbol);
                continue;
            }
            // seed per symbol so two runs with the same seed produce the same books
            Quote q = quotes.computeIfAbsent(symbol, sym -> new Quote(inst,
                    new SyntheticBook(seed ^ sym.hashCode(), inst.startMidTicks(), inst.depth(), inst.spreadTicks(), SIZES)));
            Stream s = new Stream(q, id, reqId);
            synchronized (q) {
                streams.put(key, s);
                publishSnapshot(s);
            }
        }
    }

    private void onForwardRequest(SessionID id, String reqId, char type, String symbol, String settlType) {
        String key = id + "|" + symbol + "|" + settlType;
        if (type == '2') {
            forwardStreams.remove(key);
            return;
        }
        SimInstrument inst = instruments.get(symbol);
        Tenor tenor;
        try {
            tenor = TenorCodes.parse(settlType);
        } catch (IllegalArgumentException e) {
            LOG.warn("bad SettlType {} for {}", settlType, symbol);
            return;
        }
        if (inst == null || !curve.knows(symbol) || tenor.unit() == Tenor.Unit.BROKEN) {
            LOG.warn("no forward stream for {} {}", symbol, settlType);
            return;
        }
        Quote q = quotes.computeIfAbsent(symbol, sym -> new Quote(inst,
                new SyntheticBook(seed ^ sym.hashCode(), inst.startMidTicks(), inst.depth(), inst.spreadTicks(), SIZES)));
        ForwardStream f = new ForwardStream(q, id, reqId, settlType, tenor);
        synchronized (q) {
            forwardStreams.put(key, f);
            publishForward(f);
        }
    }

    // ------------------------------------------------------------------ quickfix.Application

    @Override
    public void onCreate(SessionID id) {
        // nothing
    }

    @Override
    public void onLogon(SessionID id) {
        LOG.info("client logged on {}", id);
    }

    @Override
    public void onLogout(SessionID id) {
        LOG.info("client logged out {}", id);
        streams.values().removeIf(s -> s.session().equals(id));
        forwardStreams.values().removeIf(s -> s.session().equals(id));
    }

    @Override
    public void toAdmin(Message message, SessionID id) {
        // nothing
    }

    @Override
    public void fromAdmin(Message message, SessionID id) {
        // nothing
    }

    @Override
    public void toApp(Message message, SessionID id) {
        // nothing
    }

    @Override
    public void fromApp(Message message, SessionID id) throws FieldNotFound {
        if (MsgType.MARKET_DATA_REQUEST.equals(message.getHeader().getString(MsgType.FIELD))) {
            onMarketDataRequest(message, id);
        }
    }

    public int activeStreams() {
        return streams.size();
    }

    public int activeForwardStreams() {
        return forwardStreams.size();
    }

    @Override
    public void close() {
        ticker.shutdownNow();
        if (acceptor != null) {
            acceptor.stop();
        }
    }
}
