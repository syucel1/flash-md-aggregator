package com.turing.md.schema;

/** Bit flags in {@link Header#flags()}. */
public final class EventFlags {

    /** Last event produced from one venue message; the engine recomputes views after it (doc 03 §8). */
    public static final int LAST_IN_BATCH = 1;
    /** Part of a multi-message snapshot. */
    public static final int SNAPSHOT_PART = 1 << 1;
    /** Last part of a snapshot. */
    public static final int SNAPSHOT_LAST = 1 << 2;
    /** Set by the normaliser when the value date it computed differs from the venue's own. */
    public static final int VALUE_DATE_MISMATCH = 1 << 3;
    /** Event produced by replay tooling rather than a live venue. */
    public static final int REPLAYED = 1 << 4;

    private EventFlags() {
    }

    public static boolean isSet(int flags, int bit) {
        return (flags & bit) != 0;
    }
}
