package com.turing.md.common;

/**
 * How liquidity can be consumed. Drives additivity in the engine (design doc 01 §3.1).
 */
public enum LiquidityType {
    /** CLOB style: can hit several levels/orders at once, sizes add up. */
    SWEEPABLE(0),
    /** Single-ticket quote up to its size; rungs of one ladder do not add up. */
    FULL_AMOUNT(1);

    private final int code;

    LiquidityType(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static LiquidityType fromCode(int code) {
        return code == 1 ? FULL_AMOUNT : SWEEPABLE;
    }
}
