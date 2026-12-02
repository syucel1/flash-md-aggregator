package com.turing.md.engine.ranking;

/**
 * Orders contributions inside one aggregated price level (design doc 03 §5). Cross-venue time
 * priority isn't meaningful, so this is a policy, not FIFO. Must be deterministic and allocation free.
 */
public interface RankingPolicy {

    /**
     * Negative if contribution {@code a} ranks before {@code b}. Implementations must end with a
     * total tie-break (source id) so the output is deterministic.
     */
    int compare(int sourceIdA, byte attrsA, int priorityA, long lastUpdateA, long qtyA,
                int sourceIdB, byte attrsB, int priorityB, long lastUpdateB, long qtyB);
}
