package com.turing.md.common;

/**
 * Number of decimal places a pair's prices are scaled by.
 *
 * <p>Rule of thumb: finest venue tick + 1 digit, so forward outrights (spot + points) still fit
 * without rounding. EUR/USD trades in 0.00001 (5dp) on most venues, we keep 6. JPY quoted pairs
 * trade in 0.001, we keep 4. Pairs not listed default to 6.
 */
public final class PriceScale {

    public static final int DEFAULT = 6;
    public static final int MAX = 9;

    private static final long[] POW10 = {
        1L, 10L, 100L, 1_000L, 10_000L, 100_000L, 1_000_000L, 10_000_000L, 100_000_000L, 1_000_000_000L,
        10_000_000_000L, 100_000_000_000L, 1_000_000_000_000L, 10_000_000_000_000L, 100_000_000_000_000L,
        1_000_000_000_000_000L, 10_000_000_000_000_000L, 100_000_000_000_000_000L, 1_000_000_000_000_000_000L,
    };

    private PriceScale() {
    }

    /** Default scale for a pair, overridable from config (see {@code InstrumentConfig}). */
    public static int defaultFor(int ccyPair) {
        int quote = CcyPair.quote(ccyPair);
        if (quote == Currencies.JPY || quote == Currencies.HUF || quote == Currencies.KRW) {
            return 4;
        }
        if (quote == Currencies.INR || quote == Currencies.PHP || quote == Currencies.THB || quote == Currencies.RUB) {
            return 5;
        }
        return DEFAULT;
    }

    public static long pow10(int n) {
        if (n < 0 || n >= POW10.length) {
            throw new IllegalArgumentException("10^" + n + " out of range");
        }
        return POW10[n];
    }
}
