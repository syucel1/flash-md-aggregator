package com.turing.md.client;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.ProductType;
import com.turing.md.common.SourceState;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.calendar.ValueDateCalculator;
import com.turing.md.common.collections.Long2LongHashMap;
import com.turing.md.common.collections.Long2ObjectHashMap;
import com.turing.md.common.forward.ForwardCurve;
import com.turing.md.common.time.EpochClock;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggViews;
import com.turing.md.schema.aggregated.FilterProfile;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Market data for algos and quant models (design doc 04 §6.1):
 * <pre>
 *   MdClient client = MdClient.builder()
 *       .transport(transport)
 *       .shards(0, 1)
 *       .instruments(InstrumentSelector.spot("EURUSD"), InstrumentSelector.outright("EURUSD", "1M"))
 *       .profile(FilterProfile.EFFECTIVE)
 *       .onBook((key, label, book) -&gt; ...)
 *       .onView((key, views) -&gt; ...)
 *       .build();
 *   client.start(StartPosition.atLatestSnapshot());   // then client.poll() in your loop, or client.startThread()
 * </pre>
 * <ul>
 *   <li>a local mirror of every followed book (snapshots + updates), readable at any time</li>
 *   <li>per shard gap detection: books of that shard wait for the next snapshot, then
 *       {@code onResync}</li>
 *   <li>no conflation unless asked ({@link Builder#conflate}): then at most one callback per
 *       instrument per interval, always with the latest state</li>
 *   <li>tenors resolved by message time, so replays and live behave the same; at the 17:00 NY roll
 *       "1M" moves to its new date by itself</li>
 *   <li>forward points curves implied from the books ({@link #curve})</li>
 * </ul>
 * Single threaded: {@link #poll} (or the client's own thread) does everything; callbacks run on
 * that thread and the views they get are only valid during the call.
 */
public final class MdClient implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(MdClient.class);
    private static final int POLL_BATCH = 256;

    /** A book changed. {@code label}: "SP", "1M", or the ISO value date for a broken date. */
    @FunctionalInterface
    public interface BookListener {
        void onBook(long instrument, String label, AggBookView book);
    }

    @FunctionalInterface
    public interface ViewListener {
        void onView(long instrument, ViewsView views);
    }

    /** A book came back after a gap: everything seen before about it may have been incomplete. */
    @FunctionalInterface
    public interface ResyncListener {
        void onResync(long instrument);
    }

    /** From md.normalised, only with {@link Builder#sourceStates(boolean)}. */
    @FunctionalInterface
    public interface SourceStateListener {
        void onSourceState(int sourceId, long instrument, SourceState state, CharSequence reason);
    }

    @FunctionalInterface
    public interface TradeDateListener {
        void onRoll(int newTradeDate);
    }

    /** Counters. */
    public record Stats(long books, long views, long resyncs, long gaps, long ignoredWhileResyncing, long conflated, long rolls) {
    }

    private final Builder cfg;
    private final ClientMirror mirror;
    private final InstrumentResolver resolver;
    private final ForwardCurves curves = new ForwardCurves();
    private final ViewsView viewsView = new ViewsView();
    private final List<MdSubscription> subs = new ArrayList<>();
    private final Long2LongHashMap dirtyBooks = new Long2LongHashMap(64, 0);
    private final Long2LongHashMap lastDelivered = new Long2LongHashMap(64, Long.MIN_VALUE);
    private final Long2ObjectHashMap<AggViews> latestViews = new Long2ObjectHashMap<>(64);
    private long[] scratchKeys = new long[64];
    private long books;
    private long views;
    private long resyncs;
    private long conflated;
    private volatile boolean running;
    private Thread thread;

    private MdClient(Builder b) {
        this.cfg = b;
        this.mirror = new ClientMirror(b.profile);
        this.resolver = new InstrumentResolver(b.selectors, new ValueDateCalculator(b.calendars), new TradeDateClock(), b.labelTenors);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Subscribes to every shard's md.aggregated (and md.normalised for source states). Call once. */
    public MdClient start(StartPosition from) {
        if (!subs.isEmpty()) {
            throw new IllegalStateException("already started");
        }
        for (int shard : cfg.shards) {
            subs.add(cfg.transport.subscribe(Streams.aggregated(shard), this::onAggregated, from));
        }
        if (cfg.sourceStates) {
            subs.add(cfg.transport.subscribe(Streams.NORMALISED, this::onNormalised, StartPosition.latest()));
        }
        return this;
    }

    /** Reads what is there (up to a batch per stream) and fires callbacks. Returns messages read. */
    public int poll() {
        int n = 0;
        for (MdSubscription s : subs) {
            n += s.poll(POLL_BATCH);
        }
        if (cfg.conflateNanos > 0) {
            flushConflated(cfg.clock.nanos());
        }
        return n;
    }

    /** Runs {@link #poll} on a daemon thread with the configured wait strategy. */
    public MdClient startThread(String name) {
        running = true;
        thread = new Thread(() -> {
            int idle = 0;
            while (running) {
                if (poll() > 0) {
                    idle = 0;
                } else {
                    cfg.wait.idle(++idle);
                }
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
        return this;
    }

    // ------------------------------------------------------------------ inbound

    private void onAggregated(MdMessage m, long position) {
        if (m instanceof AggBook b) {
            onBook(b);
        } else if (m instanceof AggViews v) {
            onViews(v);
        }
    }

    private void onBook(AggBook msg) {
        if (resolver.onTime(msg.tsAgg())) {
            onRoll();
        }
        long key = msg.instrument();
        ClientMirror.Outcome o = mirror.apply(msg, resolver.wants(key));
        switch (o) {
            case NOT_WANTED:
            case IGNORED:
                return;
            case RESYNCED:
                resyncs++;
                if (cfg.onResync != null) {
                    cfg.onResync.onResync(key);
                }
                break;
            default:
                break;
        }
        ClientBook book = mirror.lastBook();
        updateCurves(book);
        if (cfg.conflateNanos > 0) {
            dirtyBooks.put(key, 1);
            return;
        }
        deliverBook(book);
    }

    private void onViews(AggViews v) {
        if (!resolver.wants(v.instrument())) {
            return;
        }
        AggViews copy = latestViews.get(v.instrument());
        if (copy == null) {
            copy = new AggViews();
            latestViews.put(v.instrument(), copy);
        }
        copy.copyFrom(v);
        views++;
        if (cfg.conflateNanos > 0) {
            dirtyBooks.put(v.instrument(), dirtyBooks.get(v.instrument()) | 2);
            return;
        }
        if (cfg.onView != null) {
            cfg.onView.onView(v.instrument(), viewsView.wrap(copy));
        }
    }

    private void onNormalised(MdMessage m, long position) {
        if (m instanceof SourceStatus s && cfg.onSourceState != null) {
            long inst = s.header().instrument();
            if (inst == InstrumentKey.NONE || resolver.wants(inst)) {
                cfg.onSourceState.onSourceState(s.header().sourceId(), inst, s.state(), s.reason());
            }
        }
    }

    private void updateCurves(ClientBook book) {
        long key = book.instrument();
        int pair = InstrumentKey.ccyPair(key);
        int spotDate = resolver.spotDate(pair);
        curves.onBook(book, spotDate);
        if (InstrumentKey.product(key) == ProductType.SPOT) {
            // spot moved: every outright's points moved with it
            mirror.forEach(b -> {
                if (InstrumentKey.ccyPair(b.instrument()) == pair && InstrumentKey.product(b.instrument()) == ProductType.OUTRIGHT) {
                    curves.onBook(b, spotDate);
                }
            });
        }
    }

    private void deliverBook(ClientBook book) {
        books++;
        if (cfg.onBook != null) {
            cfg.onBook.onBook(book.instrument(), resolver.label(book.instrument()), book);
        }
    }

    private void flushConflated(long now) {
        int n = dirtyBooks.size();
        if (n == 0) {
            return;
        }
        if (scratchKeys.length < n) {
            scratchKeys = new long[n * 2];
        }
        int k = dirtyBooks.keys(scratchKeys);
        for (int i = 0; i < k; i++) {
            long key = scratchKeys[i];
            long last = lastDelivered.get(key);
            if (last != Long.MIN_VALUE && now - last < cfg.conflateNanos) {
                conflated++;
                continue;
            }
            long what = dirtyBooks.remove(key);
            lastDelivered.put(key, now);
            ClientBook b = mirror.book(key);
            if ((what & 1) != 0 && b != null) {
                deliverBook(b);
            }
            AggViews v = latestViews.get(key);
            if ((what & 2) != 0 && v != null && cfg.onView != null) {
                cfg.onView.onView(key, viewsView.wrap(v));
            }
        }
    }

    private void onRoll() {
        LOG.info("trade date roll -> {}", resolver.tradeDate());
        curves.clear();
        mirror.retain(resolver::wants);
        if (cfg.onTradeDate != null) {
            cfg.onTradeDate.onRoll(resolver.tradeDate());
        }
    }

    // ------------------------------------------------------------------ reading at any time

    /** Current book, null if not (yet) known. Same flyweight rules as the callback's. */
    public AggBookView book(long instrument) {
        return mirror.book(instrument);
    }

    /** Points curve implied from spot and outright books, null until the pair's spot arrived. */
    public ForwardCurve curve(int ccyPair) {
        return curves.curve(ccyPair);
    }

    /** Latest views of an instrument, null if none received. */
    public ViewsView views(long instrument) {
        AggViews v = latestViews.get(instrument);
        return v == null ? null : new ViewsView().wrap(v);
    }

    public String label(long instrument) {
        return resolver.label(instrument);
    }

    public int tradeDate() {
        return resolver.tradeDate();
    }

    public Stats stats() {
        return new Stats(books, views, resyncs, mirror.gaps(), mirror.ignored(), conflated, resolver.rolls());
    }

    @Override
    public void close() {
        running = false;
        if (thread != null) {
            try {
                thread.join(1_000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        for (MdSubscription s : subs) {
            try {
                s.close();
            } catch (Exception e) {
                LOG.warn("closing subscription", e);
            }
        }
        subs.clear();
    }

    // ------------------------------------------------------------------ builder

    /** Builder; only transport and at least one instrument selector are required. */
    public static final class Builder {
        private MdTransport transport;
        private int[] shards = {0};
        private final List<InstrumentSelector> selectors = new ArrayList<>();
        private FilterProfile profile = FilterProfile.EFFECTIVE;
        private WaitStrategy wait = WaitStrategy.YIELDING;
        private long conflateNanos;
        private EpochClock clock = EpochClock.system();
        private HolidayCalendars calendars;
        private TenorSet labelTenors = TenorSet.parse("ON,TN,SN,1W,2W,3W,1M,2M,3M,4M,5M,6M,9M,1Y,18M,2Y");
        private boolean sourceStates;
        private BookListener onBook;
        private ViewListener onView;
        private ResyncListener onResync;
        private SourceStateListener onSourceState;
        private TradeDateListener onTradeDate;

        public Builder transport(MdTransport t) {
            this.transport = t;
            return this;
        }

        public Builder shards(int... ids) {
            if (ids.length == 0) {
                throw new IllegalArgumentException("at least one shard");
            }
            this.shards = ids.clone();
            return this;
        }

        public Builder instruments(InstrumentSelector... s) {
            selectors.addAll(List.of(s));
            return this;
        }

        public Builder profile(FilterProfile p) {
            this.profile = Objects.requireNonNull(p);
            return this;
        }

        public Builder waitStrategy(WaitStrategy w) {
            this.wait = Objects.requireNonNull(w);
            return this;
        }

        /** At most one callback per instrument per interval (latest state). Zero = off (default). */
        public Builder conflate(Duration d) {
            if (d.isNegative()) {
                throw new IllegalArgumentException("negative conflation");
            }
            this.conflateNanos = d.toNanos();
            return this;
        }

        /** Clock for conflation (a manual one in back-tests). Tenor resolution uses message time regardless. */
        public Builder clock(EpochClock c) {
            this.clock = Objects.requireNonNull(c);
            return this;
        }

        public Builder calendars(HolidayCalendars c) {
            this.calendars = c;
            return this;
        }

        /** Tenors used to label outright books ("1M") - which you subscribe to is set by the selectors. */
        public Builder labelTenors(TenorSet t) {
            this.labelTenors = t;
            return this;
        }

        public Builder sourceStates(boolean on) {
            this.sourceStates = on;
            return this;
        }

        public Builder onBook(BookListener l) {
            this.onBook = l;
            return this;
        }

        public Builder onView(ViewListener l) {
            this.onView = l;
            return this;
        }

        public Builder onResync(ResyncListener l) {
            this.onResync = l;
            return this;
        }

        public Builder onSourceState(SourceStateListener l) {
            this.onSourceState = l;
            this.sourceStates = true;
            return this;
        }

        public Builder onTradeDate(TradeDateListener l) {
            this.onTradeDate = l;
            return this;
        }

        public MdClient build() {
            if (transport == null) {
                throw new IllegalStateException("transport is required");
            }
            if (selectors.isEmpty()) {
                throw new IllegalStateException("no instruments selected (InstrumentSelector.any() for everything)");
            }
            if (calendars == null) {
                calendars = HolidayCalendars.bundled();
            }
            return new MdClient(this);
        }
    }
}
