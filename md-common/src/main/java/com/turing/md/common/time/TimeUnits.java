package com.turing.md.common.time;

public final class TimeUnits {

    public static final long NANOS_PER_MICRO = 1_000L;
    public static final long NANOS_PER_MILLI = 1_000_000L;
    public static final long NANOS_PER_SECOND = 1_000_000_000L;

    private TimeUnits() {
    }

    public static long millisToNanos(long ms) {
        return ms * NANOS_PER_MILLI;
    }

    public static long nanosToMicros(long ns) {
        return ns / NANOS_PER_MICRO;
    }
}
