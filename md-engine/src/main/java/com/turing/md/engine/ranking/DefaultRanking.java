package com.turing.md.engine.ranking;

import com.turing.md.common.LiquidityAttrs;

/**
 * Default policy, lexicographic:
 * <ol>
 *   <li>firm before last look</li>
 *   <li>higher configured source priority</li>
 *   <li>fresher quote (later lastUpdate)</li>
 *   <li>larger size</li>
 *   <li>lower source id (stable tie-break)</li>
 * </ol>
 */
public final class DefaultRanking implements RankingPolicy {

    @Override
    public int compare(int sourceIdA, byte attrsA, int priorityA, long lastUpdateA, long qtyA,
                       int sourceIdB, byte attrsB, int priorityB, long lastUpdateB, long qtyB) {
        boolean firmA = LiquidityAttrs.isFirm(attrsA);
        boolean firmB = LiquidityAttrs.isFirm(attrsB);
        if (firmA != firmB) {
            return firmA ? -1 : 1;
        }
        if (priorityA != priorityB) {
            return priorityA > priorityB ? -1 : 1;
        }
        if (lastUpdateA != lastUpdateB) {
            return lastUpdateA > lastUpdateB ? -1 : 1;
        }
        if (qtyA != qtyB) {
            return qtyA > qtyB ? -1 : 1;
        }
        return Integer.compare(sourceIdA, sourceIdB);
    }
}
