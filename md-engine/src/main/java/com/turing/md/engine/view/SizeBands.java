package com.turing.md.engine.view;

import com.turing.md.common.CcyPair;
import com.turing.md.common.collections.Long2ObjectHashMap;
import com.turing.md.schema.aggregated.AggViews;

import java.util.Arrays;

/**
 * Size bands per pair for the price-for-size views (doc 03 §4, OQ-11). A pair without bands gets
 * no views at all, which is also the default: views cost CPU per changed book and nobody should
 * pay for bands they didn't ask for.
 */
public final class SizeBands {

    private static final long[] NONE = new long[0];

    // primitive keys: forPair runs for every flushed book, a boxed Integer there is garbage per event
    private final Long2ObjectHashMap<long[]> byPair = new Long2ObjectHashMap<>(16);
    private long[] fallback = NONE;
    private boolean allocations;

    /** Bands for one pair, any order; duplicates dropped, sorted ascending. */
    public SizeBands pair(int ccyPair, long... sizes) {
        byPair.put(ccyPair, normalise(sizes));
        return this;
    }

    /** Bands for every pair that has none of its own. */
    public SizeBands fallback(long... sizes) {
        fallback = normalise(sizes);
        return this;
    }

    /** Also publish the combined view's allocations (OQ-12: size vs usefulness). */
    public SizeBands allocations(boolean on) {
        allocations = on;
        return this;
    }

    public boolean allocations() {
        return allocations;
    }

    public long[] forPair(int ccyPair) {
        if (byPair.isEmpty()) {
            return fallback;
        }
        long[] b = byPair.get(ccyPair);
        return b != null ? b : fallback;
    }

    public boolean any() {
        return fallback.length > 0 || !byPair.isEmpty();
    }

    private static long[] normalise(long[] sizes) {
        long[] s = Arrays.stream(sizes).distinct().sorted().toArray();
        for (long v : s) {
            if (v <= 0) {
                throw new IllegalArgumentException("size band must be > 0: " + v);
            }
        }
        if (s.length > AggViews.MAX_BANDS) {
            throw new IllegalArgumentException("at most " + AggViews.MAX_BANDS + " bands");
        }
        return s;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("SizeBands{");
        byPair.forEach((p, b) -> sb.append(CcyPair.toString((int) p)).append('=').append(Arrays.toString(b)).append(' '));
        return sb.append("default=").append(Arrays.toString(fallback)).append('}').toString();
    }
}
