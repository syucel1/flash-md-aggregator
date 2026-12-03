package com.turing.md.schema.aggregated;

import com.turing.md.common.LiquidityAttrs;

/**
 * How a consumer wants to read an aggregated book (design doc 03 §7). The engine publishes one
 * book with everything needed for all profiles (raw + effective per level, attrs and effective per
 * contribution), consumers pick:
 * <ul>
 *   <li>{@link #DISPLAY}: everything shown, sizes as quoted (raw)</li>
 *   <li>{@link #EFFECTIVE}: dealable sizes only; stale, halted and duplicate liquidity count zero</li>
 *   <li>{@link #FIRM_ONLY}: effective, and last look liquidity excluded as well</li>
 * </ul>
 */
public enum FilterProfile {
    DISPLAY,
    EFFECTIVE,
    FIRM_ONLY;

    /** Size of a level under this profile. */
    public long levelQty(AggSide side, int level) {
        switch (this) {
            case DISPLAY:
                return side.rawQty(level);
            case EFFECTIVE:
                return side.effectiveQty(level);
            case FIRM_ONLY:
                long firm = 0;
                int end = side.contribStart(level) + side.contribCount(level);
                for (int c = side.contribStart(level); c < end; c++) {
                    if (LiquidityAttrs.isFirm(side.cAttrs(c))) {
                        firm += side.cEffQty(c);
                    }
                }
                return firm;
            default:
                throw new IllegalStateException();
        }
    }

    /** Size of one contribution under this profile. */
    public long contributionQty(AggSide side, int c) {
        switch (this) {
            case DISPLAY:
                return side.cQty(c);
            case EFFECTIVE:
                return side.cEffQty(c);
            case FIRM_ONLY:
                return LiquidityAttrs.isFirm(side.cAttrs(c)) ? side.cEffQty(c) : 0;
            default:
                throw new IllegalStateException();
        }
    }

    /** Best level index with a non-zero size under this profile, or -1. */
    public int bestLevel(AggSide side) {
        for (int i = 0; i < side.levelCount(); i++) {
            if (levelQty(side, i) > 0) {
                return i;
            }
        }
        return -1;
    }
}
