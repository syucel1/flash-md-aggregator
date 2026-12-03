package com.turing.md.client;

import com.turing.md.common.Side;
import com.turing.md.schema.aggregated.FilterProfile;

/**
 * Read view of one aggregated book. A flyweight over the client's mirror: valid during the
 * callback (or the {@link MdClient#book} call) that handed it out, mutated by the next poll. Copy
 * what you keep.
 *
 * <p>Levels are best first. {@link #qty} is under the client's {@link FilterProfile}, so a level
 * may show 0 (e.g. only last look liquidity under FIRM_ONLY); {@link #rawQty} is always what is
 * displayed.
 */
public interface AggBookView {

    long instrument();

    FilterProfile profile();

    int levelCount(Side side);

    long price(Side side, int level);

    /** Size under the profile. */
    long qty(Side side, int level);

    long rawQty(Side side, int level);

    int contributionCount(Side side, int level);

    int contributionSource(Side side, int level, int k);

    long contributionQty(Side side, int level, int k);

    byte contributionAttrs(Side side, int level, int k);

    /** Best price with a non zero size under the profile, Prices.NULL if none. */
    long best(Side side);

    /** Total size under the profile from the best level down to and including {@code level}. */
    long cumulativeQty(Side side, int level);

    boolean isSynced();

    boolean isCrossed();

    boolean isHalted();

    long tsAgg();

    /** Number of messages applied to this book; changes whenever the book did. */
    long version();
}
