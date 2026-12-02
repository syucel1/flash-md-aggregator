package com.turing.md.common.time;

/**
 * Epoch-nanos clock that does not allocate.
 *
 * <p>{@code Instant.now()} allocates and {@code currentTimeMillis} only has ms resolution, so we
 * anchor {@code System.nanoTime()} to the wall clock once and re-anchor every second to follow
 * NTP/PTP corrections. Good to roughly the resolution of the anchor (a few µs); hop latencies
 * we care about are measured on the same host so the error mostly cancels.
 */
public final class SystemEpochClock implements EpochClock {

    static final SystemEpochClock INSTANCE = new SystemEpochClock();

    private static final long REANCHOR_NANOS = 1_000_000_000L;

    private volatile long anchorEpochNanos;
    private volatile long anchorMonoNanos;

    private SystemEpochClock() {
        anchor();
    }

    private void anchor() {
        // spin until the millisecond ticks so the anchor is as tight as ms resolution allows
        long ms = System.currentTimeMillis();
        long now;
        long mono;
        do {
            now = System.currentTimeMillis();
            mono = System.nanoTime();
        } while (now == ms);
        anchorMonoNanos = mono;
        anchorEpochNanos = now * 1_000_000L;
    }

    @Override
    public long nanos() {
        long mono = System.nanoTime();
        long elapsed = mono - anchorMonoNanos;
        if (elapsed > REANCHOR_NANOS) {
            synchronized (this) {
                if (System.nanoTime() - anchorMonoNanos > REANCHOR_NANOS) {
                    anchor();
                }
            }
            mono = System.nanoTime();
            elapsed = mono - anchorMonoNanos;
        }
        return anchorEpochNanos + elapsed;
    }
}
