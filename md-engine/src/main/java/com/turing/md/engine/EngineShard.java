package com.turing.md.engine;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.InstrumentState;
import com.turing.md.common.ProductType;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.SourceState;
import com.turing.md.common.collections.Long2LongHashMap;
import com.turing.md.common.collections.Long2ObjectHashMap;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.Header;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggBookUpdate;
import com.turing.md.schema.aggregated.AggViews;
import com.turing.md.schema.control.TradeDateRoll;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookEntries;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.Heartbeat;
import com.turing.md.schema.normalised.InstrumentStatus;
import com.turing.md.schema.normalised.NormalisedEvent;
import com.turing.md.schema.normalised.QuoteCancel;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.SnapshotIndex;

import java.util.Arrays;

/**
 * One engine shard (design doc 03 §1): owns every instrument of its currency pairs, single
 * threaded, deterministic. Input md.normalised, output md.aggregated.s&lt;shardId&gt;.
 *
 * <p>Determinism rules: no wall clock reads except (optionally) for tsAgg, time only advances
 * with event timestamps, iteration orders are fixed (sources by id, snapshots by instrument key).
 * Feeding the same md.normalised twice gives the same bytes out; md-replay checks exactly that.
 *
 * <p>Spot value date roll: when a source's spot data starts arriving under a later value date
 * (the normaliser rolled at 17:00 NY), the source's book is moved to the new instrument instead of
 * being rebuilt from incrementals; late events still on the old date are dropped.
 */
public final class EngineShard {

    private final EngineConfig config;
    private final SourceRegistry sources;
    private final MdPublisher out;
    private final SnapshotIndex snapshotIndex;
    private final EngineStats stats = new EngineStats();

    private final Long2ObjectHashMap<AggregatedBook> books = new Long2ObjectHashMap<>(256);
    /** (pair &lt;&lt; 32 | sourceId) -&gt; the spot instrument that source's data currently lives under. */
    private final Long2LongHashMap spotKeyBySourcePair = new Long2LongHashMap(256, InstrumentKey.NONE);
    /** Last known state per source (and per venue-level source) for books created later. */
    private final Long2LongHashMap sourceStates = new Long2LongHashMap(64, -1);

    private AggregatedBook[] dirty = new AggregatedBook[64];
    private int dirtyCount;
    private long[] keyScratch = new long[256];

    private final AggBookUpdate update = new AggBookUpdate();
    // price-for-size views (doc 03 §4): last published per instrument, publish only changes
    private final ViewBuilder viewBuilder;
    private final AggViews viewScratch = new AggViews();
    private final Long2ObjectHashMap<AggViews> lastViews = new Long2ObjectHashMap<>(64);
    private long viewSeq;
    private final AggBookSnapshot snapshot = new AggBookSnapshot();
    private long shardSeq;
    private long now;
    private long nextSnapshotNanos = Long.MIN_VALUE;

    public EngineShard(EngineConfig config, SourceRegistry sources, MdPublisher out, SnapshotIndex snapshotIndex) {
        this.config = config;
        this.sources = sources;
        this.out = out;
        this.snapshotIndex = snapshotIndex;
        this.viewBuilder = new ViewBuilder(config);
    }

    public EngineStats stats() {
        return stats;
    }

    /** Feed one md.normalised message. */
    public void onMessage(MdMessage msg) {
        stats.events++;
        boolean flush = true;
        if (msg instanceof NormalisedEvent e) {
            Header h = e.header();
            advance(h.tsNorm());
            flush = h.hasFlag(EventFlags.LAST_IN_BATCH);
            if (msg instanceof BookDelta d) {
                onDelta(d);
            } else if (msg instanceof BookSnapshot s) {
                onSnapshot(s);
            } else if (msg instanceof SourceStatus s) {
                onSourceStatus(s);
            } else if (msg instanceof Heartbeat) {
                checkStaleness();
                checkExpiry();
                checkCrossedDuration();
            } else if (msg instanceof InstrumentStatus s) {
                onInstrumentStatus(s);
            } else if (msg instanceof QuoteLadder q) {
                onQuoteLadder(q);
            } else if (msg instanceof QuoteCancel c) {
                onQuoteCancel(c);
            }
        } else if (msg instanceof TradeDateRoll r) {
            advance(r.tsNorm());
            onTradeDateRoll(r);
        }
        if (flush) {
            flush();
            maybeSnapshot();
        }
    }

    private void advance(long tsNorm) {
        if (tsNorm > now) {
            now = tsNorm;
        }
        if (nextSnapshotNanos == Long.MIN_VALUE && now > 0) {
            nextSnapshotNanos = now + config.snapshotIntervalNanos();
        }
    }

    // ------------------------------------------------------------------ book events

    private SourceBook sourceBook(Header h) {
        long key = h.instrument();
        int pair = InstrumentKey.ccyPair(key);
        if (!config.owns(pair)) {
            stats.notOurs++;
            return null;
        }
        SourceInfo info = sources.get(h.sourceId());
        if (info == null) {
            stats.unknownSource++;
            return null;
        }
        if (InstrumentKey.productCode(key) == ProductType.SPOT.code()) {
            long pk = ((long) pair << 32) | (h.sourceId() & 0xFFFF_FFFFL);
            long current = spotKeyBySourcePair.get(pk);
            if (current != InstrumentKey.NONE && current != key) {
                if (InstrumentKey.valueDate(key) < InstrumentKey.valueDate(current)) {
                    stats.lateSpotEvents++;
                    return null;
                }
                rekeySpot(h.sourceId(), current, key);
            }
            spotKeyBySourcePair.put(pk, key);
        }
        AggregatedBook ab = books.get(key);
        if (ab == null) {
            ab = new AggregatedBook(key);
            books.put(key, ab);
        }
        SourceBook sb = ab.find(h.sourceId());
        if (sb == null) {
            sb = new SourceBook(info, key);
            sb.state(knownState(h.sourceId()));
            ab.add(sb);
        }
        return sb;
    }

    private void rekeySpot(int sourceId, long from, long to) {
        AggregatedBook old = books.get(from);
        if (old == null) {
            return;
        }
        SourceBook sb = old.remove(sourceId);
        if (sb == null) {
            return;
        }
        stats.spotRekeys++;
        sb.instrument(to);
        AggregatedBook target = books.get(to);
        if (target == null) {
            target = new AggregatedBook(to);
            books.put(to, target);
        }
        target.add(sb);
        markDirty(old, sourceId, 0, now);
        old.stateChanged = true;
        markDirty(target, sourceId, 0, now);
    }

    private void onSnapshot(BookSnapshot s) {
        Header h = s.header();
        SourceBook sb = sourceBook(h);
        if (sb == null) {
            return;
        }
        if (!h.hasFlag(EventFlags.SNAPSHOT_PART) || h.hasFlag(EventFlags.SNAPSHOT_LAST) || !sb.hasSnapshot()) {
            // single message snapshot, or first page of a paged one
            sb.book().clear();
        }
        load(sb, s.bids(), Side.BID);
        load(sb, s.asks(), Side.ASK);
        sb.attrs(h.attrs());
        sb.snapshotApplied();
        touched(sb, h);
    }

    private static void load(SourceBook sb, BookEntries e, Side side) {
        for (int i = 0; i < e.count(); i++) {
            sb.book().addEntry(side, e.entryId(i), e.price(i), e.qty(i));
        }
    }

    private void onDelta(BookDelta d) {
        Header h = d.header();
        SourceBook sb = sourceBook(h);
        if (sb == null) {
            return;
        }
        sb.book().apply(d.action(), d.side(), d.entryId(), d.price(), d.qty());
        sb.attrs(h.attrs());
        touched(sb, h);
    }

    private void onInstrumentStatus(InstrumentStatus s) {
        Header h = s.header();
        SourceBook sb = sourceBook(h);
        if (sb == null) {
            return;
        }
        boolean halted = s.state() != InstrumentState.OPEN;
        if (sb.isHalted() != halted) {
            sb.halted(halted);
            config.listener().onInstrumentHalted(sb.instrument(), sb.sourceId(), halted);
            AggregatedBook ab = books.get(sb.instrument());
            ab.stateChanged = true;
            markDirty(ab, h.sourceId(), h.tsRecv(), h.tsNorm());
        }
    }

    private void onQuoteLadder(QuoteLadder q) {
        Header h = q.header();
        SourceBook sb = sourceBook(h);
        if (sb == null) {
            return;
        }
        if (!sb.isLadder()) {
            sb.ladderMode(true);
            sb.book().clear();
        }
        sb.ladder().load(q.quoteId(), q.expiryNs(), q.bids(), q.asks());
        sb.attrs(h.attrs());
        // a ladder is a full replacement, so every one is as good as a snapshot
        sb.snapshotApplied();
        stats.ladders++;
        touched(sb, h);
    }

    private void onQuoteCancel(QuoteCancel c) {
        Header h = c.header();
        SourceBook sb = sourceBook(h);
        if (sb == null) {
            return;
        }
        sb.ladder().clear();
        stats.quoteCancels++;
        touched(sb, h);
    }

    /** Ladders past their venue expiry are pulled on the next heartbeat. */
    private void checkExpiry() {
        books.forEach((key, ab) -> {
            for (int i = 0; i < ab.sourceCount(); i++) {
                SourceBook sb = ab.source(i);
                if (sb.isLadder() && !sb.ladder().isEmpty() && sb.ladder().isExpired(now)) {
                    sb.ladder().clear();
                    stats.expiredQuotes++;
                    ab.stateChanged = true;
                    markDirty(ab, sb.sourceId(), sb.lastUpdateNs(), now);
                }
            }
        });
    }

    private void touched(SourceBook sb, Header h) {
        sb.touched(h.tsRecv());
        AggregatedBook ab = books.get(sb.instrument());
        if (sb.state() == SourceState.STALE) {
            // data again: stale -> up
            sb.state(SourceState.UP);
            ab.stateChanged = true;
        }
        markDirty(ab, h.sourceId(), h.tsRecv(), h.tsNorm());
    }

    private void markDirty(AggregatedBook ab, int sourceId, long tsRecv, long tsNorm) {
        if (!ab.dirty) {
            if (dirtyCount == dirty.length) {
                dirty = Arrays.copyOf(dirty, dirtyCount << 1);
            }
            dirty[dirtyCount++] = ab;
        }
        ab.markDirty(sourceId, tsRecv, tsNorm);
    }

    // ------------------------------------------------------------------ source state

    private SourceState knownState(int sourceId) {
        long s = sourceStates.get(sourceId);
        if (s < 0) {
            s = sourceStates.get(SourceIds.venueOnly(SourceIds.venueId(sourceId)));
        }
        return s < 0 ? SourceState.UP : SourceState.fromCode((int) s);
    }

    private void onSourceStatus(SourceStatus st) {
        Header h = st.header();
        SourceState state = st.state();
        int sourceId = h.sourceId();
        boolean venueWide = SourceIds.lpSlot(sourceId) == 0;
        sourceStates.put(sourceId, state.code());
        long instrumentFilter = h.instrument();
        int venueId = SourceIds.venueId(sourceId);
        books.forEach((key, ab) -> {
            if (instrumentFilter != InstrumentKey.NONE && instrumentFilter != key) {
                return;
            }
            for (int i = 0; i < ab.sourceCount(); i++) {
                SourceBook sb = ab.source(i);
                boolean match = venueWide ? sb.source().venueId() == venueId : sb.sourceId() == sourceId;
                if (match && sb.state() != state) {
                    config.listener().onSourceStateChange(key, sb.sourceId(), sb.state(), state);
                    applyState(sb, state);
                    ab.stateChanged = true;
                    markDirty(ab, sb.sourceId(), h.tsRecv(), h.tsNorm());
                }
            }
        });
    }

    private static void applyState(SourceBook sb, SourceState state) {
        sb.state(state);
        if (state == SourceState.DOWN) {
            // session gone: the book is meaningless now, a fresh snapshot rebuilds it
            sb.clearBooks();
            sb.resetSnapshot();
        } else if (state == SourceState.RECOVERING) {
            // keep the content for diagnostics, but never show it again until a fresh snapshot
            sb.resetSnapshot();
        }
    }

    private void checkStaleness() {
        books.forEach((key, ab) -> {
            for (int i = 0; i < ab.sourceCount(); i++) {
                SourceBook sb = ab.source(i);
                if (sb.state() == SourceState.UP && sb.hasSnapshot()
                        && now - sb.lastUpdateNs() > sb.source().staleAfterMs() * 1_000_000L) {
                    config.listener().onSourceStateChange(key, sb.sourceId(), SourceState.UP, SourceState.STALE);
                    sb.state(SourceState.STALE);
                    stats.staleTransitions++;
                    ab.stateChanged = true;
                    markDirty(ab, sb.sourceId(), sb.lastUpdateNs(), now);
                }
            }
        });
    }

    private void onTradeDateRoll(TradeDateRoll r) {
        // spot re-keys lazily (see sourceBook). Outrights: past dates always go; with CLEAR every
        // outright goes, because the tenor streams behind them now point at other dates.
        boolean clearAll = config.outrightRoll() == OutrightRoll.CLEAR;
        int n = sortedKeys();
        for (int i = 0; i < n; i++) {
            long key = keyScratch[i];
            boolean expired = InstrumentKey.valueDate(key) < r.tradeDate();
            boolean outright = InstrumentKey.product(key) == ProductType.OUTRIGHT;
            if (!expired && !(clearAll && outright)) {
                continue;
            }
            AggregatedBook ab = books.get(key);
            if (ab.sourceCount() == 0) {
                continue;
            }
            while (ab.sourceCount() > 0) {
                ab.remove(ab.source(0).sourceId());
            }
            ab.stateChanged = true;
            markDirty(ab, 0, 0, now);
            if (expired) {
                stats.expiredInstruments++;
            } else {
                stats.rolledOutrights++;
            }
        }
    }

    /** Crossed books are normal for a moment; for longer than crossAlertMs someone should look. */
    private void checkCrossedDuration() {
        books.forEach((key, ab) -> {
            if (ab.crossedSince != 0 && !ab.crossAlerted && now - ab.crossedSince > config.crossAlertNanos()) {
                ab.crossAlerted = true;
                stats.crossedAlerts++;
                config.listener().onCrossedTooLong(key, ab.bestBid(), ab.bestAsk(), now - ab.crossedSince);
            }
        });
    }

    private void trackCrossed(AggregatedBook ab) {
        boolean crossed = ab.crossFlags() != 0;
        if (crossed && ab.crossedSince == 0) {
            ab.crossedSince = now;
        } else if (!crossed && ab.crossedSince != 0) {
            if (ab.crossAlerted) {
                config.listener().onUncrossed(ab.instrument(), now - ab.crossedSince);
            }
            ab.crossedSince = 0;
            ab.crossAlerted = false;
        }
    }

    // ------------------------------------------------------------------ output

    private void flush() {
        for (int i = 0; i < dirtyCount; i++) {
            AggregatedBook ab = dirty[i];
            dirty[i] = null;
            ab.rebuild(config);
            trackCrossed(ab);
            update.reset();
            int changed = ab.writeChanges(update);
            if (changed > 0 || ab.stateChanged) {
                fillHeader(update, ab);
                if (ab.stateChanged) {
                    update.flags(update.flags() | AggBook.FLAG_STATE_CHANGE);
                }
                out.publish(update);
                stats.updatesPublished++;
            }
            ab.commit();
            publishViews(ab);
            if (ab.isEmpty()) {
                books.remove(ab.instrument());
                lastViews.remove(ab.instrument());
            }
        }
        dirtyCount = 0;
    }

    private void fillHeader(AggBook msg, AggregatedBook ab) {
        msg.shardId(config.shardId())
                .shardSeq(++shardSeq)
                .instrument(ab.instrument())
                .tsAgg(config.wallClock() != null ? config.wallClock().nanos() : now)
                .trigger(ab.triggerSourceId, ab.triggerTsRecv, ab.triggerTsNorm)
                .bestPrices(ab.bestBid(), ab.bestAsk())
                .flags(ab.crossFlags() | (ab.anyHalted() ? AggBook.FLAG_HALTED : 0));
    }

    private void maybeSnapshot() {
        if (nextSnapshotNanos == Long.MIN_VALUE || now < nextSnapshotNanos) {
            return;
        }
        nextSnapshotNanos = now + config.snapshotIntervalNanos();
        int n = sortedKeys();
        long first = -1;
        for (int i = 0; i < n; i++) {
            AggregatedBook ab = books.get(keyScratch[i]);
            snapshot.reset();
            fillHeader(snapshot, ab);
            ab.writeFull(snapshot);
            long pos = out.publish(snapshot);
            stats.snapshotsPublished++;
            if (first < 0) {
                first = pos;
            }
        }
        if (first >= 0 && snapshotIndex != null) {
            snapshotIndex.record(first);
        }
        snapshotViews(n);
    }

    /**
     * Views of a book that just changed, if its pair has size bands and the result differs from
     * what was last published. Source books can move without the top levels moving (an FA rung
     * beyond maxDepth), so this runs for every flushed book, not only for changed levels.
     */
    private void publishViews(AggregatedBook ab) {
        long key = ab.instrument();
        long[] bands = config.sizeBands().forPair(InstrumentKey.ccyPair(key));
        if (bands.length == 0) {
            return;
        }
        viewScratch.reset();
        viewScratch.header(config.shardId(), 0, shardSeq, key, tsAgg(), 0);
        viewBuilder.compute(ab, bands, viewScratch);
        AggViews last = lastViews.get(key);
        if (last != null && last.sameContentAs(viewScratch)) {
            return;
        }
        viewScratch.header(config.shardId(), ++viewSeq, shardSeq, key, tsAgg(), 0);
        out.publish(viewScratch);
        stats.viewsPublished++;
        if (last == null) {
            last = new AggViews();
            lastViews.put(key, last);
        }
        last.copyFrom(viewScratch);
    }

    /** Snapshot cycle: re-send the views too, so a late joiner has them without waiting for a change. */
    private void snapshotViews(int n) {
        for (int i = 0; i < n; i++) {
            AggViews v = lastViews.get(keyScratch[i]);
            if (v == null) {
                continue;
            }
            viewScratch.copyFrom(v);
            viewScratch.header(config.shardId(), ++viewSeq, shardSeq, v.instrument(), tsAgg(), AggViews.FLAG_SNAPSHOT);
            out.publish(viewScratch);
            stats.viewsPublished++;
        }
    }

    private long tsAgg() {
        return config.wallClock() != null ? config.wallClock().nanos() : now;
    }

    private int sortedKeys() {
        if (keyScratch.length < books.size()) {
            keyScratch = new long[books.size() * 2];
        }
        int n = books.keys(keyScratch);
        Arrays.sort(keyScratch, 0, n);
        return n;
    }

    // ------------------------------------------------------------------ introspection (tests, ops)

    public int instrumentCount() {
        return books.size();
    }

    public long now() {
        return now;
    }

    /** Source state for an instrument, or null if the engine doesn't have that source/instrument. */
    public SourceState sourceState(long instrument, int sourceId) {
        AggregatedBook ab = books.get(instrument);
        SourceBook sb = ab == null ? null : ab.find(sourceId);
        return sb == null ? null : sb.state();
    }
}
