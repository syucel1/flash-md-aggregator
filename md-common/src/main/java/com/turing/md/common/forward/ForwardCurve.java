package com.turing.md.common.forward;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Dates;
import com.turing.md.common.Prices;

import java.util.Arrays;

/**
 * Forward points for one pair by value date, as quoted (pillars) plus linear interpolation in
 * calendar days for anything in between - which is how a broken date outright is priced when no
 * venue streams that exact date.
 *
 * <p>Spot is an implicit pillar with zero points on both sides. Pre-spot dates (ON, TN) sit to the
 * left of it with their own quoted points; in FX the convention is that those are quoted as the
 * swap from that date <em>to</em> spot, but here they're stored in the same "outright minus spot"
 * sense as everything else, so the curve is one monotone date axis.
 *
 * <p>No extrapolation: past the last pillar (or before the first) the answer is "unknown", because
 * a made-up 2Y from a 1Y quote is worse than no number on a trader's screen.
 *
 * <p>Pillars are kept in sorted primitive arrays; updates are frequent (every ladder), lookups too.
 * Not thread safe.
 */
public final class ForwardCurve {

    /** Result of a lookup. */
    public record Quote(int valueDate, long bidPoints, long askPoints, boolean interpolated) {
        public boolean isKnown() {
            return !Prices.isNull(bidPoints) && !Prices.isNull(askPoints);
        }

        public long midPoints() {
            return OutrightMath.midPoints(bidPoints, askPoints);
        }
    }

    private static final int INITIAL = 16;

    private final int ccyPair;
    private int spotDate;
    private int[] dates = new int[INITIAL];
    private long[] bid = new long[INITIAL];
    private long[] ask = new long[INITIAL];
    private long[] updatedNs = new long[INITIAL];
    private int count;

    public ForwardCurve(int ccyPair, int spotDate) {
        this.ccyPair = ccyPair;
        this.spotDate = spotDate;
    }

    public int ccyPair() {
        return ccyPair;
    }

    public int spotDate() {
        return spotDate;
    }

    /** Trade date roll: new spot, and pillars at or before the old spot are gone. */
    public void roll(int newSpotDate, int newTradeDate) {
        this.spotDate = newSpotDate;
        int w = 0;
        for (int i = 0; i < count; i++) {
            if (dates[i] >= newTradeDate && dates[i] != newSpotDate) {
                dates[w] = dates[i];
                bid[w] = bid[i];
                ask[w] = ask[i];
                updatedNs[w] = updatedNs[i];
                w++;
            }
        }
        count = w;
    }

    /** Sets (or replaces) the pillar for a value date. Either side may be {@link Prices#NULL}. */
    public void put(int valueDate, long bidPoints, long askPoints, long nowNs) {
        if (valueDate == spotDate) {
            return; // spot is zero by definition
        }
        int i = Arrays.binarySearch(dates, 0, count, valueDate);
        if (i < 0) {
            i = -i - 1;
            ensure(count + 1);
            System.arraycopy(dates, i, dates, i + 1, count - i);
            System.arraycopy(bid, i, bid, i + 1, count - i);
            System.arraycopy(ask, i, ask, i + 1, count - i);
            System.arraycopy(updatedNs, i, updatedNs, i + 1, count - i);
            count++;
            dates[i] = valueDate;
        }
        bid[i] = bidPoints;
        ask[i] = askPoints;
        updatedNs[i] = nowNs;
    }

    public boolean remove(int valueDate) {
        int i = Arrays.binarySearch(dates, 0, count, valueDate);
        if (i < 0) {
            return false;
        }
        int tail = count - i - 1;
        System.arraycopy(dates, i + 1, dates, i, tail);
        System.arraycopy(bid, i + 1, bid, i, tail);
        System.arraycopy(ask, i + 1, ask, i, tail);
        System.arraycopy(updatedNs, i + 1, updatedNs, i, tail);
        count--;
        return true;
    }

    /** Drops pillars not updated since {@code olderThanNs}; returns how many went. */
    public int expire(long olderThanNs) {
        int w = 0;
        int gone = 0;
        for (int i = 0; i < count; i++) {
            if (updatedNs[i] >= olderThanNs) {
                dates[w] = dates[i];
                bid[w] = bid[i];
                ask[w] = ask[i];
                updatedNs[w] = updatedNs[i];
                w++;
            } else {
                gone++;
            }
        }
        count = w;
        return gone;
    }

    public int pillarCount() {
        return count;
    }

    public int pillarDate(int i) {
        return dates[i];
    }

    /**
     * Points for a value date: exact pillar, spot (zero), or interpolated between the neighbours
     * (spot counts as a neighbour). Unknown sides come back as {@link Prices#NULL}.
     */
    public Quote quote(int valueDate) {
        if (valueDate == spotDate) {
            return new Quote(valueDate, 0, 0, false);
        }
        int i = Arrays.binarySearch(dates, 0, count, valueDate);
        if (i >= 0) {
            return new Quote(valueDate, bid[i], ask[i], false);
        }
        int ins = -i - 1;
        // neighbours, with spot slotted in as a virtual pillar
        int loDate = Dates.NONE;
        long loBid = Prices.NULL;
        long loAsk = Prices.NULL;
        int hiDate = Dates.NONE;
        long hiBid = Prices.NULL;
        long hiAsk = Prices.NULL;
        if (ins > 0) {
            loDate = dates[ins - 1];
            loBid = bid[ins - 1];
            loAsk = ask[ins - 1];
        }
        if (ins < count) {
            hiDate = dates[ins];
            hiBid = bid[ins];
            hiAsk = ask[ins];
        }
        if (spotDate < valueDate && (loDate == Dates.NONE || spotDate > loDate)) {
            loDate = spotDate;
            loBid = 0;
            loAsk = 0;
        } else if (spotDate > valueDate && (hiDate == Dates.NONE || spotDate < hiDate)) {
            hiDate = spotDate;
            hiBid = 0;
            hiAsk = 0;
        }
        if (loDate == Dates.NONE || hiDate == Dates.NONE) {
            return new Quote(valueDate, Prices.NULL, Prices.NULL, true);
        }
        long d0 = Dates.toEpochDay(loDate);
        long d1 = Dates.toEpochDay(hiDate);
        long d = Dates.toEpochDay(valueDate);
        return new Quote(valueDate, interp(d0, loBid, d1, hiBid, d), interp(d0, loAsk, d1, hiAsk, d), true);
    }

    private static long interp(long d0, long v0, long d1, long v1, long d) {
        if (Prices.isNull(v0) || Prices.isNull(v1)) {
            return Prices.NULL;
        }
        return OutrightMath.interpolate(d0, v0, d1, v1, d);
    }

    /** Outright bid / ask for a date given the current spot bid / ask. */
    public long outrightBid(int valueDate, long spotBid) {
        return OutrightMath.outright(spotBid, quote(valueDate).bidPoints());
    }

    public long outrightAsk(int valueDate, long spotAsk) {
        return OutrightMath.outright(spotAsk, quote(valueDate).askPoints());
    }

    private void ensure(int n) {
        if (dates.length < n) {
            int cap = Math.max(n, dates.length * 2);
            dates = Arrays.copyOf(dates, cap);
            bid = Arrays.copyOf(bid, cap);
            ask = Arrays.copyOf(ask, cap);
            updatedNs = Arrays.copyOf(updatedNs, cap);
        }
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(CcyPair.toString(ccyPair)).append(" spot ").append(Dates.toIsoString(spotDate)).append(" {");
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(Dates.toIsoString(dates[i])).append('=').append(bid[i]).append('/').append(ask[i]);
        }
        return sb.append('}').toString();
    }
}
