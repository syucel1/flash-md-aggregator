package com.turing.md.common.time;

/** Wall-clock time in nanoseconds since the epoch. Only adapters (tsRecv) and the normaliser (tsNorm) read it. */
@FunctionalInterface
public interface EpochClock {

    long nanos();

    static EpochClock system() {
        return SystemEpochClock.INSTANCE;
    }
}
