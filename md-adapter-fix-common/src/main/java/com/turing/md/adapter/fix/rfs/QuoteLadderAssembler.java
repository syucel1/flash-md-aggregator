package com.turing.md.adapter.fix.rfs;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.raw.RawMdEvent;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Builds full amount ladders out of per-amount quotes. On RFS venues every (LP, amount) is its own
 * quote stream: BankA's 1m, 5m and 10m EURUSD 1M prices arrive as three unrelated 35=S messages.
 * Downstream a ladder is one complete replacement per LP (design doc 02 §4.2), so this keeps the
 * latest quote per band and republishes the whole ladder whenever any band changes.
 *
 * <p>A band leaves the ladder when the LP cancels it, when its ValidUntilTime passes, or when the
 * request behind it is cancelled; a ladder with no bands left goes out as QUOTE_CANCEL.
 *
 * <p>Owned by the adapter's I/O thread; the timer must hop onto it (or lock) before calling
 * {@link #expire}.
 */
public final class QuoteLadderAssembler {

    /** One side's price, as the venue wrote it (mantissa / exponent), or absent. */
    public record Px(long mantissa, int exponent) {
    }

    /** Latest quote for one band. */
    public record BandQuote(long size, Px bid, Px ask, String quoteId, long validUntilNs) {
    }

    /** Ladder identity: one per (symbol, tenor, LP). */
    public record LadderKey(String symbol, String tenor, String lp) {
    }

    private static final class Ladder {
        final TreeMap<Long, BandQuote> bands = new TreeMap<>();
        int settlDate;
        Px spotRef;
        boolean points;
        long tsVenue;
    }

    private final RawEventWriter writer;
    // insertion ordered: withdrawals go out in a stable order (replays compare bytes)
    private final Map<LadderKey, Ladder> ladders = new LinkedHashMap<>();
    private long published;
    private long withdrawals;
    private long expiredBands;

    public QuoteLadderAssembler(RawEventWriter writer) {
        this.writer = writer;
    }

    /**
     * New or replaced quote for a band; publishes the LP's ladder.
     *
     * @param points  prices are forward points (in pips), not outrights
     * @param spotRef venue's spot for the quote, may be null
     */
    public void onQuote(LadderKey key, BandQuote q, int settlDate, Px spotRef, boolean points, long tsVenue, long tsRecv) {
        Ladder l = ladders.computeIfAbsent(key, k -> new Ladder());
        if (q.bid() == null && q.ask() == null) {
            // one-sided pull of both sides = the band is gone
            if (l.bands.remove(q.size()) != null) {
                publish(key, l, tsRecv);
            }
            return;
        }
        l.bands.put(q.size(), q);
        if (settlDate != 0) {
            l.settlDate = settlDate;
        }
        if (spotRef != null) {
            l.spotRef = spotRef;
        }
        l.points = points;
        l.tsVenue = tsVenue;
        publish(key, l, tsRecv);
    }

    /** LP withdrew one band (or all bands with size 0). */
    public void onCancel(LadderKey key, long size, long tsRecv) {
        Ladder l = ladders.get(key);
        if (l == null) {
            return;
        }
        boolean changed;
        if (size <= 0) {
            changed = !l.bands.isEmpty();
            l.bands.clear();
        } else {
            changed = l.bands.remove(size) != null;
        }
        if (changed) {
            publish(key, l, tsRecv);
        }
    }

    /** Request for (symbol, tenor, size) cancelled on our side: that band goes from every LP. */
    public void onStreamGone(RfsStreamKey stream, long tsRecv) {
        for (Map.Entry<LadderKey, Ladder> e : new ArrayList<>(ladders.entrySet())) {
            LadderKey k = e.getKey();
            if (k.symbol().equals(stream.symbol()) && k.tenor().equals(stream.tenor())
                    && e.getValue().bands.remove(stream.size()) != null) {
                publish(k, e.getValue(), tsRecv);
            }
        }
    }

    /** Drops bands whose ValidUntilTime has passed; returns how many. */
    public int expire(long nowNs) {
        int n = 0;
        for (Map.Entry<LadderKey, Ladder> e : new ArrayList<>(ladders.entrySet())) {
            Ladder l = e.getValue();
            boolean changed = false;
            for (Iterator<BandQuote> it = l.bands.values().iterator(); it.hasNext(); ) {
                BandQuote q = it.next();
                if (q.validUntilNs() > 0 && q.validUntilNs() <= nowNs) {
                    it.remove();
                    changed = true;
                    n++;
                }
            }
            if (changed) {
                publish(e.getKey(), l, nowNs);
            }
        }
        expiredBands += n;
        return n;
    }

    /** Session gone: every ladder withdrawn. */
    public int withdrawAll(long tsRecv) {
        int n = 0;
        for (Map.Entry<LadderKey, Ladder> e : new ArrayList<>(ladders.entrySet())) {
            if (!e.getValue().bands.isEmpty()) {
                e.getValue().bands.clear();
                publish(e.getKey(), e.getValue(), tsRecv);
                n++;
            }
        }
        ladders.clear();
        return n;
    }

    private void publish(LadderKey key, Ladder l, long tsRecv) {
        RawMdEvent e = writer.begin(tsRecv).symbol(key.symbol()).tenor(key.tenor()).lpName(key.lp()).tsVenue(l.tsVenue)
                .settlDate(l.settlDate).flags(EventFlags.LAST_IN_BATCH);
        if (l.bands.isEmpty()) {
            e.kind(RawMdEvent.Kind.QUOTE_CANCEL);
            writer.publish();
            ladders.remove(key);
            withdrawals++;
            return;
        }
        e.kind(RawMdEvent.Kind.QUOTE).priceKind(l.points ? RawMdEvent.PRICE_POINTS : RawMdEvent.PRICE_OUTRIGHT);
        if (l.spotRef != null) {
            e.spotRef(l.spotRef.mantissa(), l.spotRef.exponent());
        }
        long expiry = 0;
        String ref = null;
        int pos = 0;
        for (BandQuote q : l.bands.values()) {
            if (q.bid() != null) {
                e.addEntry(0, 0, 0, q.bid().mantissa(), q.bid().exponent(), q.size(), 0, pos);
            }
            if (q.ask() != null) {
                e.addEntry(0, 1, 0, q.ask().mantissa(), q.ask().exponent(), q.size(), 0, pos);
            }
            pos++;
            if (q.validUntilNs() > 0 && (expiry == 0 || q.validUntilNs() < expiry)) {
                expiry = q.validUntilNs();
            }
            ref = q.quoteId();
        }
        e.expiryNs(expiry);
        if (ref != null) {
            e.quoteRef(ref);
        }
        writer.publish();
        published++;
    }

    public int ladderCount() {
        return ladders.size();
    }

    /** Bands in a ladder, for health / tests. */
    public List<Long> bandsOf(LadderKey key) {
        Ladder l = ladders.get(key);
        return l == null ? List.of() : new ArrayList<>(l.bands.keySet());
    }

    public long published() {
        return published;
    }

    public long withdrawals() {
        return withdrawals;
    }

    public long expiredBands() {
        return expiredBands;
    }
}
