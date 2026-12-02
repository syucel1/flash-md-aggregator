package com.turing.md.normaliser;

import com.turing.md.common.BookAction;
import com.turing.md.common.Dates;
import com.turing.md.common.EntryKind;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.InstrumentState;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.ProductType;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceState;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TradeDateTracker;
import com.turing.md.common.calendar.ValueDateCalculator;
import com.turing.md.common.collections.Long2LongHashMap;
import com.turing.md.common.forward.ForwardPoints;
import com.turing.md.common.forward.OutrightMath;
import com.turing.md.common.time.EpochClock;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.Header;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.control.TradeDateRoll;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookEntries;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.Heartbeat;
import com.turing.md.schema.normalised.InstrumentStatus;
import com.turing.md.schema.normalised.LadderRungs;
import com.turing.md.schema.normalised.QuoteCancel;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;
import com.turing.md.transport.MdPublisher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.RoundingMode;

/**
 * raw.&lt;venue&gt; -&gt; md.normalised (design doc 02 §5). Single threaded: one instance is fed
 * by tailers on all raw streams from one thread, which gives md.normalised its total order.
 *
 * <p>Stages per raw event: adapterSeq check, source resolution, symbol + value date resolution
 * (cached per trade date), price/size scaling, attribute enrichment, sanity checks, publish.
 *
 * <p>Handles book events (snapshots, incrementals), full amount quote ladders, session events,
 * heartbeats and the trade date roll. Inverted venue symbols are rejected until a venue actually
 * needs them.
 */
public final class Normaliser {

    private static final Logger LOG = LoggerFactory.getLogger(Normaliser.class);

    private final NormaliserConfig config;
    private final MdPublisher out;
    private final EpochClock clock;
    private final ValueDateCalculator valueDates;
    private final VenueSpotRefs spotRefs = new VenueSpotRefs();
    private final TradeDateTracker tradeDate;
    private final InstrumentCache instruments = new InstrumentCache();
    private final Long2LongHashMap lastAdapterSeq = new Long2LongHashMap(16, -1);
    private final Long2LongHashMap sourceByLpHash = new Long2LongHashMap(64, -1);
    /** Reference mid per instrument for the off-market check; last seen snapshot mid of any source. */
    private final Long2LongHashMap referenceMid = new Long2LongHashMap(256, Prices.NULL);
    private final NormaliserStats stats = new NormaliserStats();

    private final BookSnapshot snapshot = new BookSnapshot();
    private final BookDelta delta = new BookDelta();
    private final QuoteCancel quoteCancel = new QuoteCancel();
    private final QuoteLadder ladder = new QuoteLadder();
    private final SourceStatus sourceStatus = new SourceStatus();
    private final InstrumentStatus instrumentStatus = new InstrumentStatus();
    private final Heartbeat heartbeat = new Heartbeat();
    private final TradeDateRoll roll = new TradeDateRoll();

    private long nextHeartbeatNanos;

    public Normaliser(NormaliserConfig config, MdPublisher out, EpochClock clock) {
        this.config = config;
        this.out = out;
        this.clock = clock;
        this.valueDates = new ValueDateCalculator(config.calendars());
        this.tradeDate = new TradeDateTracker(config.tradeDateClock());
        tradeDate.onTime(clock.nanos());
    }

    public NormaliserStats stats() {
        return stats;
    }

    /** Entry point for messages from any raw stream. */
    public void onMessage(MdMessage msg) {
        long now = clock.nanos();
        checkRoll(now);
        if (msg instanceof RawMdEvent e) {
            stats.rawEvents++;
            onRawMd(e, now);
        } else if (msg instanceof RawSessionEvent s) {
            stats.rawEvents++;
            onRawSession(s, now);
        }
        maybeHeartbeat(now);
    }

    /** Call when the raw tailers had nothing; keeps heartbeats (the engine's clock) going. */
    public void onIdle() {
        long now = clock.nanos();
        checkRoll(now);
        maybeHeartbeat(now);
    }

    // ------------------------------------------------------------------ stage 1: adapter sequence

    private boolean checkAdapterSeq(int venueId, long seq) {
        long last = lastAdapterSeq.get(venueId);
        lastAdapterSeq.put(venueId, seq);
        if (last >= 0 && seq != last + 1) {
            // internal fault: we lost raw events between adapter and normaliser. Distrust the venue's books.
            stats.adapterGaps++;
            LOG.error("adapterSeq gap on venue {}: expected {} got {}", venueId, last + 1, seq);
            return false;
        }
        return true;
    }

    // ------------------------------------------------------------------ market data

    private void onRawMd(RawMdEvent e, long now) {
        VenueRules venue = config.venue(e.venueId());
        if (venue == null) {
            stats.unknownVenue++;
            return;
        }
        if (!checkAdapterSeq(e.venueId(), e.adapterSeq())) {
            publishStatus(e.venueId(), SourceIds.venueOnly(e.venueId()), InstrumentKey.NONE, SourceState.RECOVERING,
                    "internal adapterSeq gap", e.tsRecv(), now);
        }
        int sourceId = resolveSource(venue, e.lpName());
        if (sourceId == SourceIds.NONE) {
            stats.unknownSource++;
            return;
        }
        SourceInfo source = config.sources().get(sourceId);
        if (source == null) {
            stats.unknownSource++;
            return;
        }
        InstrumentCache.Entry inst = resolveInstrument(venue, e);
        if (inst == null) {
            return;
        }
        switch (e.kind()) {
            case SNAPSHOT:
                publishSnapshot(e, venue, source, inst, now);
                break;
            case INCREMENTAL:
                publishDeltas(e, venue, source, inst, now);
                break;
            case QUOTE:
                publishLadder(e, venue, source, inst, now);
                break;
            case QUOTE_CANCEL:
                publishQuoteCancel(e, source, inst, now, QuoteCancel.REASON_WITHDRAWN);
                break;
            case SECURITY_STATUS:
                instrumentStatus.reset();
                fillHeader(instrumentStatus.header(), e, source, inst, now, EntryKind.LEVEL).addFlags(EventFlags.LAST_IN_BATCH);
                instrumentStatus.state(InstrumentState.fromCode(e.statusCode()));
                publish(instrumentStatus);
                break;
            default:
                stats.ignoredKinds++;
                break;
        }
    }

    private int resolveSource(VenueRules venue, CharSequence lpName) {
        if (lpName.length() == 0) {
            return SourceIds.venueOnly(venue.venueId());
        }
        long h = InstrumentCache.hash(venue.venueId(), lpName, "");
        long cached = sourceByLpHash.get(h);
        if (cached >= 0) {
            return (int) cached;
        }
        int s = venue.sourceFor(lpName);
        if (s != SourceIds.NONE) {
            sourceByLpHash.put(h, s);
        }
        return s;
    }

    private InstrumentCache.Entry resolveInstrument(VenueRules venue, RawMdEvent e) {
        CharSequence tenorText = e.tenor().length() == 0 ? "SP" : e.tenor();
        long h = InstrumentCache.hash(venue.venueId(), e.symbol(), tenorText);
        InstrumentCache.Entry hit = instruments.get(h, venue.venueId(), e.symbol(), tenorText);
        if (hit != null) {
            checkVenueSettlDate(hit, e);
            return hit;
        }
        // slow path, once per (venue, symbol, tenor, trade date)
        String symbol = e.symbol().toString();
        String tenorCode = tenorText.toString();
        int pair;
        try {
            pair = venue.symbols().ccyPair(symbol);
        } catch (IllegalArgumentException ex) {
            stats.unknownSymbol++;
            LOG.warn("venue {}: unknown symbol '{}'", venue.name(), symbol);
            return null;
        }
        if (venue.symbols().isInverted(symbol)) {
            stats.invertedRejected++;
            return null;
        }
        Tenor tenor;
        try {
            tenor = TenorCodes.parse(tenorCode, venue.tenorAliases());
        } catch (IllegalArgumentException ex) {
            stats.unknownSymbol++;
            LOG.warn("venue {}: bad tenor '{}' for {}", venue.name(), tenorCode, symbol);
            return null;
        }
        int valueDate;
        if (tenor.unit() == Tenor.Unit.BROKEN) {
            if (e.settlDate() == 0) {
                stats.unknownSymbol++;
                return null;
            }
            valueDate = e.settlDate();
        } else {
            valueDate = valueDates.valueDate(pair, tradeDate.tradeDate(), tenor);
        }
        ProductType product = tenor.unit() == Tenor.Unit.SPOT ? ProductType.SPOT : ProductType.OUTRIGHT;
        long key = InstrumentKey.of(pair, product, valueDate);
        InstrumentCache.Entry entry = new InstrumentCache.Entry(venue.venueId(), symbol, tenorCode, pair, key,
                config.priceScale(pair), valueDate, product == ProductType.SPOT ? "" : tenor.code());
        instruments.put(h, entry);
        LOG.info("venue {}: {} {} -> {}", venue.name(), symbol, tenorCode, InstrumentKey.toString(key));
        checkVenueSettlDate(entry, e);
        return entry;
    }

    /** Venue's own settlement date wins for display, but a mismatch with ours is worth knowing about. */
    private void checkVenueSettlDate(InstrumentCache.Entry inst, RawMdEvent e) {
        if (e.settlDate() != 0 && e.settlDate() != inst.valueDate) {
            stats.valueDateMismatch++;
            e.flags(e.flags() | EventFlags.VALUE_DATE_MISMATCH);
        }
    }

    private Header fillHeader(Header h, RawMdEvent e, SourceInfo source, InstrumentCache.Entry inst, long now, EntryKind kind) {
        return h.venueId(e.venueId())
                .sourceId(source.sourceId())
                .instrument(inst.instrument)
                .venueSeq(e.venueSeq())
                .adapterSeq(e.adapterSeq())
                .tsVenue(e.tsVenue())
                .tsRecv(e.tsRecv())
                .tsNorm(now)
                .flags(e.flags() & ~(EventFlags.LAST_IN_BATCH))
                .attrs(source.defaultAttrs(kind));
    }

    private void publishSnapshot(RawMdEvent e, VenueRules venue, SourceInfo source, InstrumentCache.Entry inst, long now) {
        snapshot.reset();
        boolean byOrder = false;
        for (int i = 0; i < e.entryCount(); i++) {
            if (e.entryId(i) != 0) {
                byOrder = true;
                break;
            }
        }
        fillHeader(snapshot.header(), e, source, inst, now, byOrder ? EntryKind.ORDER : EntryKind.LEVEL);
        snapshot.header().addFlags(e.flags() & EventFlags.LAST_IN_BATCH);
        long bestBid = Prices.NULL;
        long bestAsk = Prices.NULL;
        for (int i = 0; i < e.entryCount(); i++) {
            long px = scalePrice(e, i, inst);
            long qty = scaleQty(e, i, venue);
            if (px <= 0 || qty <= 0) {
                stats.badEntries++;
                continue;
            }
            Side side = Side.fromCode(e.side(i));
            long id = e.entryId(i) != 0 ? e.entryId(i) : px;
            snapshot.side(side).add(px, qty, id);
            if (side == Side.BID && (bestBid == Prices.NULL || px > bestBid)) {
                bestBid = px;
            } else if (side == Side.ASK && (bestAsk == Prices.NULL || px < bestAsk)) {
                bestAsk = px;
            }
        }
        sortBestFirst(snapshot.bids(), Side.BID);
        sortBestFirst(snapshot.asks(), Side.ASK);
        if (bestBid != Prices.NULL && bestAsk != Prices.NULL && bestBid < bestAsk) {
            referenceMid.put(inst.instrument, Prices.mid(bestBid, bestAsk));
        }
        if (inst.spot) {
            spotRefs.update(venue.venueId(), inst.ccyPair, bestBid, bestAsk, e.tsRecv());
        }
        countOffMarket(snapshot.bids(), inst.instrument);
        countOffMarket(snapshot.asks(), inst.instrument);
        publish(snapshot);
    }

    private void publishDeltas(RawMdEvent e, VenueRules venue, SourceInfo source, InstrumentCache.Entry inst, long now) {
        int n = e.entryCount();
        int last = -1;
        for (int i = n - 1; i >= 0; i--) {
            if (isUsable(e, i, inst, venue)) {
                last = i;
                break;
            }
        }
        for (int i = 0; i < n; i++) {
            if (!isUsable(e, i, inst, venue)) {
                stats.badEntries++;
                continue;
            }
            long px = scalePrice(e, i, inst);
            long qty = scaleQty(e, i, venue);
            BookAction action = BookAction.fromCode(e.action(i));
            delta.reset();
            fillHeader(delta.header(), e, source, inst, now, e.entryId(i) != 0 ? EntryKind.ORDER : EntryKind.LEVEL);
            if (i == last && (e.flags() & EventFlags.LAST_IN_BATCH) != 0) {
                delta.header().addFlags(EventFlags.LAST_IN_BATCH);
            }
            long id = e.entryId(i) != 0 ? e.entryId(i) : px;
            delta.set(action, Side.fromCode(e.side(i)), id, px, action == BookAction.DELETE ? 0 : qty);
            if (action != BookAction.DELETE && isOffMarket(px, inst.instrument)) {
                stats.offMarket++;
            }
            publish(delta);
        }
    }

    /**
     * A streamed ladder: each entry is one rung (side, size, price). Published as one QuoteLadder,
     * rungs sorted by size; an empty ladder means the LP pulled its prices.
     *
     * <p>Forwards (design doc 01 §5): rung prices always leave here as outrights. Venues that quote
     * points only get them added to <em>their own</em> spot - the spotRef on the event if they sent
     * one, otherwise the last spot they showed us; no spot at all and the ladder is dropped, an old
     * one and the ladder goes out INDICATIVE. Tenor code, spotRef and top-rung points ride along.
     */
    private void publishLadder(RawMdEvent e, VenueRules venue, SourceInfo source, InstrumentCache.Entry inst, long now) {
        ladder.reset();
        fillHeader(ladder.header(), e, source, inst, now, EntryKind.QUOTE).addFlags(EventFlags.LAST_IN_BATCH);
        ladder.quoteId(quoteIdOf(e.quoteRef())).expiryNs(e.expiryNs());

        long spotBid = Prices.NULL;
        long spotAsk = Prices.NULL;
        boolean indicative = false;
        if (!inst.spot) {
            if (e.hasSpotRef()) {
                spotBid = Prices.fromDecimal(e.spotRefMantissa(), e.spotRefExponent(), inst.priceScale, RoundingMode.HALF_EVEN);
                spotAsk = spotBid;
            } else {
                VenueSpotRefs.Ref ref = spotRefs.get(venue.venueId(), inst.ccyPair);
                if (ref != null && ref.isTwoWay()) {
                    spotBid = ref.bid;
                    spotAsk = ref.ask;
                    indicative = e.isPoints() && e.tsRecv() - ref.tsRecv > config.spotRefMaxAgeNanos();
                }
            }
            if (e.isPoints() && Prices.isNull(spotBid)) {
                stats.pointsWithoutSpot++;
                return;
            }
        }

        for (int i = 0; i < e.entryCount(); i++) {
            if (e.side(i) < 0 || e.side(i) > 1) {
                stats.badEntries++;
                continue;
            }
            Side side = Side.fromCode(e.side(i));
            long px;
            if (e.isPoints() && !inst.spot) {
                long pts = ForwardPoints.fromPips(e.priceMantissa(i), e.priceExponent(i), inst.ccyPair, inst.priceScale);
                px = OutrightMath.outright(side == Side.BID ? spotBid : spotAsk, pts);
            } else {
                px = scalePrice(e, i, inst);
            }
            long qty = scaleQty(e, i, venue);
            if (px <= 0 || qty <= 0) {
                stats.badEntries++;
                continue;
            }
            LadderRungs rungs = ladder.side(side);
            if (rungs.count() == LadderRungs.MAX_RUNGS) {
                stats.badEntries++;
                continue;
            }
            rungs.add(qty, px);
            if (isOffMarket(px, inst.instrument)) {
                stats.offMarket++;
            }
        }
        if (ladder.isEmpty()) {
            publishQuoteCancel(e, source, inst, now, QuoteCancel.REASON_EMPTY_LADDER);
            return;
        }
        sortBySize(ladder.bids());
        sortBySize(ladder.asks());
        if (inst.spot) {
            long b = ladder.bids().count() > 0 ? ladder.bids().price(0) : Prices.NULL;
            long a = ladder.asks().count() > 0 ? ladder.asks().price(0) : Prices.NULL;
            spotRefs.update(venue.venueId(), inst.ccyPair, b, a, e.tsRecv());
        } else {
            forwardAttributes(inst, spotBid, spotAsk);
            stats.forwardLadders++;
            if (e.isPoints()) {
                stats.pointsConverted++;
            }
            if (indicative) {
                ladder.header().attrs(LiquidityAttrs.withIndicative(ladder.header().attrs(), true));
                stats.indicativeForwards++;
            }
        }
        stats.ladders++;
        publish(ladder);
    }

    private void forwardAttributes(InstrumentCache.Entry inst, long spotBid, long spotAsk) {
        ladder.tenorCode(inst.tenorCode);
        if (Prices.isNull(spotBid) || Prices.isNull(spotAsk)) {
            return;
        }
        ladder.spotRef(spotBid == spotAsk ? spotBid : Prices.mid(spotBid, spotAsk));
        long bp = ladder.bids().count() > 0 ? OutrightMath.points(ladder.bids().price(0), spotBid) : Prices.NULL;
        long ap = ladder.asks().count() > 0 ? OutrightMath.points(ladder.asks().price(0), spotAsk) : Prices.NULL;
        ladder.points(bp, ap);
    }

    private void publishQuoteCancel(RawMdEvent e, SourceInfo source, InstrumentCache.Entry inst, long now, int reason) {
        quoteCancel.reset();
        fillHeader(quoteCancel.header(), e, source, inst, now, EntryKind.QUOTE).addFlags(EventFlags.LAST_IN_BATCH);
        quoteCancel.quoteId(quoteIdOf(e.quoteRef())).reason(reason);
        publish(quoteCancel);
    }

    /** Venue quote references are text; we carry a stable 63 bit hash of them. */
    static long quoteIdOf(CharSequence ref) {
        long h = 1125899906842597L;
        for (int i = 0; i < ref.length(); i++) {
            h = 31 * h + ref.charAt(i);
        }
        return h & Long.MAX_VALUE;
    }

    /** Rungs by size, ascending; ladders are short, insertion sort in place via a scratch copy. */
    private final long[] rungScratchSize = new long[LadderRungs.MAX_RUNGS];
    private final long[] rungScratchPrice = new long[LadderRungs.MAX_RUNGS];

    private void sortBySize(LadderRungs r) {
        int n = r.count();
        for (int i = 0; i < n; i++) {
            long sz = r.size(i);
            long px = r.price(i);
            int j = i - 1;
            while (j >= 0 && rungScratchSize[j] > sz) {
                rungScratchSize[j + 1] = rungScratchSize[j];
                rungScratchPrice[j + 1] = rungScratchPrice[j];
                j--;
            }
            rungScratchSize[j + 1] = sz;
            rungScratchPrice[j + 1] = px;
        }
        r.clear();
        for (int i = 0; i < n; i++) {
            r.add(rungScratchSize[i], rungScratchPrice[i]);
        }
    }

    private boolean isUsable(RawMdEvent e, int i, InstrumentCache.Entry inst, VenueRules venue) {
        if (e.action(i) < 0 || e.action(i) > 2 || e.side(i) < 0 || e.side(i) > 1) {
            return false;
        }
        long px = scalePrice(e, i, inst);
        if (px <= 0) {
            return false;
        }
        return e.action(i) == BookAction.DELETE.code() || scaleQty(e, i, venue) > 0;
    }

    private static long scalePrice(RawMdEvent e, int i, InstrumentCache.Entry inst) {
        return Prices.fromDecimal(e.priceMantissa(i), e.priceExponent(i), inst.priceScale, RoundingMode.HALF_EVEN);
    }

    private static long scaleQty(RawMdEvent e, int i, VenueRules venue) {
        return Prices.fromDecimal(e.sizeMantissa(i), e.sizeExponent(i), 0, RoundingMode.DOWN) * venue.sizeMultiplier();
    }

    private boolean isOffMarket(long px, long instrument) {
        long mid = referenceMid.get(instrument);
        if (mid == Prices.NULL) {
            return false;
        }
        long band = mid / 10_000 * config.offMarketBps();
        return Math.abs(px - mid) > band;
    }

    private void countOffMarket(BookEntries entries, long instrument) {
        for (int i = 0; i < entries.count(); i++) {
            if (isOffMarket(entries.price(i), instrument)) {
                stats.offMarket++;
            }
        }
    }

    /**
     * Venues almost always send best first; check that without allocating and only fall back to
     * a copy + insertion sort when they don't (rare, snapshot path only).
     */
    private static void sortBestFirst(BookEntries entries, Side side) {
        int n = entries.count();
        boolean sorted = true;
        for (int i = 1; i < n && sorted; i++) {
            sorted = side.compare(entries.price(i - 1), entries.price(i)) <= 0;
        }
        if (sorted) {
            return;
        }
        long[] px = new long[n];
        long[] qty = new long[n];
        long[] id = new long[n];
        for (int i = 0; i < n; i++) {
            long p = entries.price(i);
            long q = entries.qty(i);
            long d = entries.entryId(i);
            int j = i - 1;
            while (j >= 0 && side.compare(px[j], p) > 0) {
                px[j + 1] = px[j];
                qty[j + 1] = qty[j];
                id[j + 1] = id[j];
                j--;
            }
            px[j + 1] = p;
            qty[j + 1] = q;
            id[j + 1] = d;
        }
        entries.clear();
        for (int i = 0; i < n; i++) {
            entries.add(px[i], qty[i], id[i]);
        }
    }

    // ------------------------------------------------------------------ session events

    private void onRawSession(RawSessionEvent s, long now) {
        VenueRules venue = config.venue(s.venueId());
        if (venue == null) {
            stats.unknownVenue++;
            return;
        }
        checkAdapterSeq(s.venueId(), s.adapterSeq());
        int sourceId = resolveSource(venue, s.lpName());
        if (sourceId == SourceIds.NONE) {
            stats.unknownSource++;
            return;
        }
        SourceState state;
        switch (s.type()) {
            case LOGON:
            case RECOVERED:
                state = SourceState.UP;
                break;
            case LOGOUT:
                state = SourceState.DOWN;
                break;
            case GAP_DETECTED:
                state = SourceState.RECOVERING;
                break;
            case VENUE_SILENT:
                state = SourceState.STALE;
                break;
            case HEARTBEAT:
            default:
                return;
        }
        // venue level events apply to every source of the venue: the engine fans out on venueId
        publishStatus(s.venueId(), sourceId, InstrumentKey.NONE, state, s.text(), s.tsRecv(), now);
    }

    private void publishStatus(int venueId, int sourceId, long instrument, SourceState state, CharSequence reason, long tsRecv, long now) {
        sourceStatus.reset();
        sourceStatus.header().venueId(venueId).sourceId(sourceId).instrument(instrument).tsRecv(tsRecv).tsNorm(now)
                .flags(EventFlags.LAST_IN_BATCH);
        sourceStatus.state(state).reason(reason);
        publish(sourceStatus);
    }

    // ------------------------------------------------------------------ time

    private void checkRoll(long now) {
        int previous = tradeDate.onTime(now);
        if (previous != 0) {
            stats.tradeDateRolls++;
            instruments.clear();
            spotRefs.clear(); // yesterday's spot is today's TN: no use for building outrights
            LOG.info("trade date roll {} -> {}", Dates.toIsoString(previous), Dates.toIsoString(tradeDate.tradeDate()));
            roll.reset();
            roll.set(previous, tradeDate.tradeDate(), now);
            publish(roll);
        }
    }

    private void maybeHeartbeat(long now) {
        if (now >= nextHeartbeatNanos) {
            heartbeat.reset();
            heartbeat.header().tsNorm(now).tsRecv(now).flags(EventFlags.LAST_IN_BATCH);
            publish(heartbeat);
            nextHeartbeatNanos = now + config.heartbeatIntervalNanos();
        }
    }

    private void publish(MdMessage m) {
        out.publish(m);
        stats.published++;
    }

    /** Current trade date, for tooling. */
    public int tradeDate() {
        return tradeDate.tradeDate();
    }

    /** For tests: the resolved instrument of a venue symbol (spot). */
    long instrumentFor(int venueId, String symbol) {
        VenueRules venue = config.venue(venueId);
        int pair = venue.symbols().ccyPair(symbol);
        return InstrumentKey.spot(pair, valueDates.spotDate(pair, tradeDate.tradeDate()));
    }
}
