package com.turing.md.engine.book;

import com.turing.md.common.Side;
import com.turing.md.schema.normalised.LadderRungs;

/**
 * One LP's streamed full amount ladder for one instrument (design doc 03 §2). Replaced
 * wholesale by every QuoteLadder, never merged.
 *
 * <p>A rung (size S, price P) means "I'll deal up to S in one ticket at P". Rungs are not
 * additive: dealable at price p or better is the <b>largest</b> rung priced at p or better,
 * which is what {@link #cumulativeEffective} returns. Raw size per price level is the plain sum of
 * the rungs quoted at that price (what a naive screen would show).
 */
public final class LadderBook implements BookView {

    private final LadderSide bids = new LadderSide(Side.BID);
    private final LadderSide asks = new LadderSide(Side.ASK);
    private long quoteId;
    private long expiryNs;

    /** Rungs grouped into distinct price levels, best first, with cumulative effective. */
    private static final class LadderSide {
        final Side side;
        final long[] rungSize = new long[LadderRungs.MAX_RUNGS];
        final long[] rungPrice = new long[LadderRungs.MAX_RUNGS];
        int rungs;
        final long[] price = new long[LadderRungs.MAX_RUNGS];
        final long[] raw = new long[LadderRungs.MAX_RUNGS];
        final long[] cum = new long[LadderRungs.MAX_RUNGS];
        int levels;

        LadderSide(Side side) {
            this.side = side;
        }

        void load(LadderRungs r) {
            rungs = 0;
            for (int i = 0; i < r.count(); i++) {
                if (r.size(i) > 0 && r.price(i) > 0) {
                    rungSize[rungs] = r.size(i);
                    rungPrice[rungs] = r.price(i);
                    rungs++;
                }
            }
            rebuildLevels();
        }

        void clear() {
            rungs = 0;
            levels = 0;
        }

        private void rebuildLevels() {
            levels = 0;
            for (int i = 0; i < rungs; i++) {
                long p = rungPrice[i];
                int at = 0;
                while (at < levels && side.compare(price[at], p) < 0) {
                    at++;
                }
                if (at < levels && price[at] == p) {
                    raw[at] += rungSize[i];
                    continue;
                }
                System.arraycopy(price, at, price, at + 1, levels - at);
                System.arraycopy(raw, at, raw, at + 1, levels - at);
                price[at] = p;
                raw[at] = rungSize[i];
                levels++;
            }
            // cumulative effective: biggest single rung priced at this level or better
            long best = 0;
            for (int l = 0; l < levels; l++) {
                for (int i = 0; i < rungs; i++) {
                    if (rungPrice[i] == price[l] && rungSize[i] > best) {
                        best = rungSize[i];
                    }
                }
                cum[l] = best;
            }
        }
    }

    public void load(long newQuoteId, long newExpiryNs, LadderRungs bidRungs, LadderRungs askRungs) {
        this.quoteId = newQuoteId;
        this.expiryNs = newExpiryNs;
        bids.load(bidRungs);
        asks.load(askRungs);
    }

    public void clear() {
        bids.clear();
        asks.clear();
        quoteId = 0;
        expiryNs = 0;
    }

    private LadderSide s(Side side) {
        return side == Side.BID ? bids : asks;
    }

    public long quoteId() {
        return quoteId;
    }

    /** 0 = no explicit expiry. */
    public long expiryNs() {
        return expiryNs;
    }

    public boolean isExpired(long nowNs) {
        return expiryNs != 0 && nowNs > expiryNs;
    }

    public int rungCount(Side side) {
        return s(side).rungs;
    }

    public long rungSize(Side side, int i) {
        return s(side).rungSize[i];
    }

    public long rungPrice(Side side, int i) {
        return s(side).rungPrice[i];
    }

    /** Largest rung on the side, i.e. the most this LP will deal in one ticket. */
    public long maxSize(Side side) {
        LadderSide x = s(side);
        return x.levels == 0 ? 0 : x.cum[x.levels - 1];
    }

    /**
     * Best price at which this LP deals {@code qty} in one ticket: the price of the smallest rung
     * with size &gt;= qty, or {@link Long#MIN_VALUE} if no rung is big enough.
     */
    public long priceForSize(Side side, long qty) {
        LadderSide x = s(side);
        long bestSize = Long.MAX_VALUE;
        long px = Long.MIN_VALUE;
        for (int i = 0; i < x.rungs; i++) {
            long sz = x.rungSize[i];
            if (sz >= qty && (sz < bestSize || (sz == bestSize && side.isBetter(x.rungPrice[i], px)))) {
                bestSize = sz;
                px = x.rungPrice[i];
            }
        }
        return px;
    }

    @Override
    public int levelCount(Side side) {
        return s(side).levels;
    }

    @Override
    public long price(Side side, int level) {
        return s(side).price[level];
    }

    @Override
    public long rawQty(Side side, int level) {
        return s(side).raw[level];
    }

    @Override
    public boolean hasCumulativeEffective() {
        return true;
    }

    @Override
    public long cumulativeEffective(Side side, int level) {
        return s(side).cum[level];
    }

    @Override
    public boolean isEmpty() {
        return bids.levels == 0 && asks.levels == 0;
    }
}
