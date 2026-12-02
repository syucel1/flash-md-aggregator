package com.turing.md.replay;

import com.turing.md.common.BookAction;
import com.turing.md.common.CcyPair;
import com.turing.md.common.EntryKind;
import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.SourceState;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.Header;
import com.turing.md.schema.control.TradeDateRoll;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.Heartbeat;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.transport.MdPublisher;

import java.util.Random;
import java.util.TreeMap;

/**
 * Deterministic md.normalised stream for golden tests: three venues, three pairs, books that move,
 * batched incrementals, heartbeats, a gap + recovery, a session drop, a quiet period long enough to
 * go stale, and a spot value date roll half way through. Same seed = same bytes, always.
 *
 * <p>It's deliberately independent of the normaliser, so a golden failure points at the engine.
 */
public final class SyntheticNormalisedFeed {

    public static final int[] PAIRS = {CcyPair.parse("EURUSD"), CcyPair.parse("GBPUSD"), CcyPair.parse("USDJPY")};
    private static final long[] START_MID = {1_053_125, 1_274_550, 1_512_340};
    private static final long[] TICK = {5, 5, 10};
    private static final long START_NANOS = 1_796_216_000_000_000_000L;
    private static final int SPOT_BEFORE = 20261204;
    private static final int SPOT_AFTER = 20261207;

    private final long seed;
    private final int events;

    public SyntheticNormalisedFeed(long seed, int events) {
        this.seed = seed;
        this.events = events;
    }

    public static SourceRegistry sources() {
        return new SourceRegistry()
                .add(new SourceInfo(SourceIds.venueOnly(1), "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(SourceIds.venueOnly(2), "CBOEFX", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 5, 2_000))
                .add(new SourceInfo(SourceIds.venueOnly(3), "LMAX", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 5, 2_000));
    }

    /** Writes the whole feed to {@code out}; returns the number of messages written. */
    public long writeTo(MdPublisher out) {
        Random rnd = new Random(seed);
        // book state per (venue, pair, side): price -> qty, so deltas are always consistent
        @SuppressWarnings({"unchecked", "rawtypes"})
        TreeMap<Long, Long>[][][] books = new TreeMap[4][PAIRS.length][2];
        BookSnapshot snap = new BookSnapshot();
        BookDelta delta = new BookDelta();
        SourceStatus status = new SourceStatus();
        Heartbeat hb = new Heartbeat();
        TradeDateRoll roll = new TradeDateRoll();
        byte attrs = LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL);
        long now = START_NANOS;
        long written = 0;
        int spotDate = SPOT_BEFORE;
        long nextHeartbeat = now;

        for (int venue = 1; venue <= 3; venue++) {
            for (int p = 0; p < PAIRS.length; p++) {
                now += 10_000;
                written += snapshot(out, snap, books, venue, p, spotDate, now, attrs, rnd);
            }
        }
        for (int i = 0; i < events; i++) {
            now += 50_000 + rnd.nextInt(200_000); // 50-250us between venue messages
            if (now >= nextHeartbeat) {
                hb.reset();
                hb.header().tsNorm(now).tsRecv(now).flags(EventFlags.LAST_IN_BATCH);
                out.publish(hb);
                written++;
                nextHeartbeat = now + 100_000_000L;
            }
            if (i == events / 2) {
                roll.set(20261203, 20261204, now);
                out.publish(roll);
                written++;
                spotDate = SPOT_AFTER;
            }
            int venue = 1 + rnd.nextInt(3);
            int p = rnd.nextInt(PAIRS.length);
            if (i == events / 4) {
                // gap on venue 2 -> recovering, snapshot, up
                written += status(out, status, 2, SourceState.RECOVERING, now);
                now += 1_000_000;
                for (int q = 0; q < PAIRS.length; q++) {
                    written += snapshot(out, snap, books, 2, q, spotDate, now, attrs, rnd);
                }
                written += status(out, status, 2, SourceState.UP, now);
                continue;
            }
            if (i == events / 3) {
                // venue 3 drops, everything else carries on for 3s (venue 3 books go away), then it logs back on
                written += status(out, status, 3, SourceState.DOWN, now);
                long until = now + 3_000_000_000L;
                while (now < until) {
                    now += 100_000_000L;
                    hb.reset();
                    hb.header().tsNorm(now).tsRecv(now).flags(EventFlags.LAST_IN_BATCH);
                    out.publish(hb);
                    written++;
                }
                nextHeartbeat = now + 100_000_000L;
                written += status(out, status, 3, SourceState.UP, now);
                for (int q = 0; q < PAIRS.length; q++) {
                    written += snapshot(out, snap, books, 3, q, spotDate, now, attrs, rnd);
                }
                continue;
            }
            if (venue == 3 && p == 2 && rnd.nextInt(4) == 0) {
                continue; // venue 3 is quiet on USDJPY now and then -> goes stale sometimes
            }
            int changes = 1 + rnd.nextInt(4);
            for (int c = 0; c < changes; c++) {
                written += randomDelta(out, delta, books, venue, p, spotDate, now, attrs, rnd, c == changes - 1);
            }
        }
        return written;
    }

    private static long snapshot(MdPublisher out, BookSnapshot snap, TreeMap<Long, Long>[][][] books, int venue, int p,
                                 int spotDate, long now, byte attrs, Random rnd) {
        TreeMap<Long, Long> bids = new TreeMap<>();
        TreeMap<Long, Long> asks = new TreeMap<>();
        long mid = START_MID[p] + (rnd.nextInt(21) - 10) * TICK[p];
        for (int l = 0; l < 8; l++) {
            bids.put(mid - (l + 1) * TICK[p], (1 + rnd.nextInt(5)) * 1_000_000L);
            asks.put(mid + (l + 1) * TICK[p], (1 + rnd.nextInt(5)) * 1_000_000L);
        }
        books[venue][p][0] = bids;
        books[venue][p][1] = asks;
        snap.reset();
        header(snap.header(), venue, p, spotDate, now, attrs, true);
        for (Long px : bids.descendingKeySet()) {
            snap.bids().addLevel(px, bids.get(px));
        }
        for (Long px : asks.keySet()) {
            snap.asks().addLevel(px, asks.get(px));
        }
        out.publish(snap);
        return 1;
    }

    private static long randomDelta(MdPublisher out, BookDelta d, TreeMap<Long, Long>[][][] books, int venue, int p, int spotDate,
                                    long now, byte attrs, Random rnd, boolean last) {
        int side = rnd.nextInt(2);
        TreeMap<Long, Long> book = books[venue][p][side];
        TreeMap<Long, Long> other = books[venue][p][1 - side];
        BookAction action;
        long px;
        long qty;
        int r = rnd.nextInt(10);
        if (r < 5 && !book.isEmpty()) {
            px = pick(book, rnd);
            action = BookAction.CHANGE;
            qty = (1 + rnd.nextInt(8)) * 500_000L;
            book.put(px, qty);
        } else if (r < 7 && book.size() > 2) {
            px = pick(book, rnd);
            action = BookAction.DELETE;
            qty = 0;
            book.remove(px);
        } else {
            // new level somewhere around the touch, but never crossing this venue's own book
            long anchor = book.isEmpty() ? START_MID[p] : (side == 0 ? book.lastKey() : book.firstKey());
            px = anchor + (side == 0 ? 1 : -1) * (rnd.nextInt(5) - 2) * TICK[p];
            if (!other.isEmpty() && (side == 0 ? px >= other.firstKey() : px <= other.lastKey())) {
                px = side == 0 ? other.firstKey() - TICK[p] : other.lastKey() + TICK[p];
            }
            action = book.containsKey(px) ? BookAction.CHANGE : BookAction.NEW;
            qty = (1 + rnd.nextInt(8)) * 500_000L;
            book.put(px, qty);
        }
        d.reset();
        header(d.header(), venue, p, spotDate, now, attrs, last);
        d.set(action, side == 0 ? Side.BID : Side.ASK, px, px, qty);
        out.publish(d);
        return 1;
    }

    private static long pick(TreeMap<Long, Long> book, Random rnd) {
        int idx = rnd.nextInt(book.size());
        for (Long k : book.keySet()) {
            if (idx-- == 0) {
                return k;
            }
        }
        throw new IllegalStateException();
    }

    private static long status(MdPublisher out, SourceStatus s, int venue, SourceState state, long now) {
        s.reset();
        s.header().venueId(venue).sourceId(SourceIds.venueOnly(venue)).instrument(InstrumentKey.NONE).tsRecv(now).tsNorm(now)
                .flags(EventFlags.LAST_IN_BATCH);
        s.state(state).reason("synthetic");
        out.publish(s);
        return 1;
    }

    private static void header(Header h, int venue, int p, int spotDate, long now, byte attrs, boolean last) {
        h.venueId(venue).sourceId(SourceIds.venueOnly(venue)).instrument(InstrumentKey.spot(PAIRS[p], spotDate))
                .tsRecv(now).tsNorm(now).attrs(attrs).flags(last ? EventFlags.LAST_IN_BATCH : 0);
    }
}
