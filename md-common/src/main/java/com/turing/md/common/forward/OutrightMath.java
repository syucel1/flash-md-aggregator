package com.turing.md.common.forward;

import com.turing.md.common.Prices;

/**
 * Outright = spot + points, per side. Bid outright uses spot bid and bid points, ask uses ask:
 * the market maker earns both spreads, which is why outright spreads are wider than spot spreads.
 * All values scaled longs at the pair's scale; {@link Prices#NULL} propagates.
 */
public final class OutrightMath {

    private OutrightMath() {
    }

    public static long outright(long spot, long points) {
        if (Prices.isNull(spot) || Prices.isNull(points)) {
            return Prices.NULL;
        }
        return Math.addExact(spot, points);
    }

    /** Points implied by an outright and the spot it was built from. */
    public static long points(long outright, long spot) {
        if (Prices.isNull(outright) || Prices.isNull(spot)) {
            return Prices.NULL;
        }
        return Math.subtractExact(outright, spot);
    }

    /** Mid of two points values, rounded toward zero (so a symmetric quote's mid is exact). */
    public static long midPoints(long bidPoints, long askPoints) {
        if (Prices.isNull(bidPoints) || Prices.isNull(askPoints)) {
            return Prices.NULL;
        }
        return (bidPoints + askPoints) / 2;
    }

    /** Spread of the outright in scaled units: (spotAsk + askPts) - (spotBid + bidPts). */
    public static long outrightSpread(long spotBid, long spotAsk, long bidPoints, long askPoints) {
        long b = outright(spotBid, bidPoints);
        long a = outright(spotAsk, askPoints);
        if (Prices.isNull(b) || Prices.isNull(a)) {
            return Prices.NULL;
        }
        return a - b;
    }

    /**
     * Linear interpolation between two (day, value) pillars, rounded half away from zero.
     * Days are calendar days from any common origin.
     */
    public static long interpolate(long d0, long v0, long d1, long v1, long d) {
        if (d1 == d0) {
            return v0;
        }
        // v0 + (v1 - v0) * (d - d0) / (d1 - d0), in long with rounding; values are small (points)
        long num = Math.multiplyExact(v1 - v0, d - d0);
        long den = d1 - d0;
        long q = num / den;
        long r = num % den;
        if (Math.abs(r) * 2 >= Math.abs(den)) {
            q += (num < 0) == (den < 0) ? 1 : -1;
        }
        return v0 + q;
    }
}
