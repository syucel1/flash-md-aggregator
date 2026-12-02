package com.turing.md.transport;

/** Where a new subscription starts reading. */
public sealed interface StartPosition
        permits StartPosition.Earliest, StartPosition.Latest, StartPosition.AtPosition, StartPosition.AtLatestSnapshot {

    /** From the first message still in the stream (replay, recovery of the engine from md.normalised). */
    record Earliest() implements StartPosition {
    }

    /** Only messages published after subscribing. */
    record Latest() implements StartPosition {
    }

    /** From a specific position (inclusive), e.g. one saved by a consumer before a restart. */
    record AtPosition(long position) implements StartPosition {
    }

    /**
     * From the start of the most recent snapshot cycle recorded in the stream's
     * {@link SnapshotIndex}; falls back to {@link Earliest} if there is none yet. This is how GUI
     * gateways and md-client bootstrap without a request/response path (design doc 04 §4).
     */
    record AtLatestSnapshot() implements StartPosition {
    }

    static StartPosition earliest() {
        return new Earliest();
    }

    static StartPosition latest() {
        return new Latest();
    }

    static StartPosition at(long position) {
        return new AtPosition(position);
    }

    static StartPosition atLatestSnapshot() {
        return new AtLatestSnapshot();
    }
}
