package com.turing.md.engine.book;

import com.turing.md.common.Side;

/**
 * What the aggregation layer needs from a source book, whatever kind it is (design doc 03 §2).
 * Levels are distinct prices, best first.
 */
public interface BookView {

    int levelCount(Side side);

    long price(Side side, int level);

    /** Displayed size at that price (for a ladder: the sum of the rungs quoted at that price). */
    long rawQty(Side side, int level);

    /**
     * True if sizes are not additive and {@link #cumulativeEffective} must be used instead of a
     * running sum of {@link #rawQty} (full amount ladders).
     */
    boolean hasCumulativeEffective();

    /** Dealable from this source at {@code price(level)} or better. Only for {@link #hasCumulativeEffective()} books. */
    long cumulativeEffective(Side side, int level);

    boolean isEmpty();
}
