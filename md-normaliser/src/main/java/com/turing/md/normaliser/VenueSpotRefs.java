package com.turing.md.normaliser;

import com.turing.md.common.Prices;
import com.turing.md.common.collections.Long2ObjectHashMap;

/**
 * Last spot bid / ask each venue showed us per pair, so a forward quoted in points only can be
 * turned into an outright with <em>that venue's own</em> spot (design doc 01 §5: never another
 * venue's, the points were priced against this one's). Fed from the venue's spot snapshots and spot
 * ladders; cleared at the trade date roll, when spot itself moves to a new date.
 *
 * <p>One small holder per (venue, pair), allocated on first sight; updates are field writes.
 */
final class VenueSpotRefs {

    /** Mutable, owned by the normaliser thread. */
    static final class Ref {
        long bid = Prices.NULL;
        long ask = Prices.NULL;
        long tsRecv;

        boolean isTwoWay() {
            return !Prices.isNull(bid) && !Prices.isNull(ask);
        }
    }

    private final Long2ObjectHashMap<Ref> refs = new Long2ObjectHashMap<>(64);

    static long key(int venueId, int ccyPair) {
        return ((long) venueId << 32) | (ccyPair & 0xFFFF_FFFFL);
    }

    void update(int venueId, int ccyPair, long bid, long ask, long tsRecv) {
        long k = key(venueId, ccyPair);
        Ref r = refs.get(k);
        if (r == null) {
            r = new Ref();
            refs.put(k, r);
        }
        if (!Prices.isNull(bid)) {
            r.bid = bid;
        }
        if (!Prices.isNull(ask)) {
            r.ask = ask;
        }
        r.tsRecv = tsRecv;
    }

    /** Null if this venue never showed us a spot for the pair (this trade date). */
    Ref get(int venueId, int ccyPair) {
        return refs.get(key(venueId, ccyPair));
    }

    void clear() {
        refs.clear();
    }

    int size() {
        return refs.size();
    }
}
