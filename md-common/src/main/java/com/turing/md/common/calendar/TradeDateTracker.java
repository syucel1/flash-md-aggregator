package com.turing.md.common.calendar;

/**
 * Holds the current trade date and tells the caller when it rolled. Cheap to call per event:
 * one long comparison until the roll time is reached.
 */
public final class TradeDateTracker {

    private final TradeDateClock clock;
    private int tradeDate;
    private long nextRollNanos = Long.MIN_VALUE;

    public TradeDateTracker(TradeDateClock clock) {
        this.clock = clock;
    }

    /**
     * Advances to {@code nowNanos}. Returns the previous trade date if a roll happened (so the
     * caller can publish TradeDateRoll), or 0 if nothing changed. The very first call initialises
     * and returns 0.
     */
    public int onTime(long nowNanos) {
        if (nowNanos < nextRollNanos) {
            return 0;
        }
        int previous = tradeDate;
        tradeDate = clock.tradeDate(nowNanos);
        nextRollNanos = clock.nextRollNanos(nowNanos);
        return previous != 0 && previous != tradeDate ? previous : 0;
    }

    public int tradeDate() {
        if (tradeDate == 0) {
            throw new IllegalStateException("tracker not initialised, call onTime first");
        }
        return tradeDate;
    }

    public long nextRollNanos() {
        return nextRollNanos;
    }
}
