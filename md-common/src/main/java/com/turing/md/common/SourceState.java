package com.turing.md.common;

/** Health of a market data source (venue or LP stream behind a venue). See design doc 02 §7. */
public enum SourceState {
    UNKNOWN(0),
    UP(1),
    /** No update within the staleness threshold; data kept but excluded from effective views. */
    STALE(2),
    /** Gap detected, waiting for a fresh snapshot. Excluded from all aggregated views. */
    RECOVERING(3),
    DOWN(4);

    private static final SourceState[] BY_CODE = values();

    private final int code;

    SourceState(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    /** Whether data from a source in this state may appear in the aggregated book at all. */
    public boolean isDisplayable() {
        return this == UP || this == STALE;
    }

    public static SourceState fromCode(int code) {
        if (code < 0 || code >= BY_CODE.length) {
            throw new IllegalArgumentException("unknown source state " + code);
        }
        return BY_CODE[code];
    }
}
