package com.turing.md.common.time;

/** Test / replay clock. Not thread safe on purpose: tests drive it from one thread. */
public final class ManualClock implements EpochClock {

    private long nanos;

    public ManualClock(long startNanos) {
        this.nanos = startNanos;
    }

    @Override
    public long nanos() {
        return nanos;
    }

    public void set(long nanos) {
        this.nanos = nanos;
    }

    public long advance(long deltaNanos) {
        nanos += deltaNanos;
        return nanos;
    }

    public long advanceMillis(long millis) {
        return advance(millis * 1_000_000L);
    }
}
