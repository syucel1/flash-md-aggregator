package com.turing.md.common;

/** Book side. BID = buyers (higher is better), ASK = sellers (lower is better). */
public enum Side {
    BID(0),
    ASK(1);

    private final int code;

    Side(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public Side opposite() {
        return this == BID ? ASK : BID;
    }

    /** True if {@code a} is a strictly better price than {@code b} on this side. */
    public boolean isBetter(long a, long b) {
        return this == BID ? a > b : a < b;
    }

    /** True if {@code a} is better or equal to {@code b} on this side. */
    public boolean isBetterOrEqual(long a, long b) {
        return this == BID ? a >= b : a <= b;
    }

    /**
     * Comparator style result: negative if {@code a} sorts first (is better), positive if {@code b}
     * sorts first, 0 if equal. Books keep the best price at index 0.
     */
    public int compare(long a, long b) {
        return this == BID ? Long.compare(b, a) : Long.compare(a, b);
    }

    public static Side fromCode(int code) {
        if (code == 0) {
            return BID;
        }
        if (code == 1) {
            return ASK;
        }
        throw new IllegalArgumentException("unknown side code " + code);
    }
}
