package com.turing.md.adapter;

/**
 * Tracks one venue sequence (e.g. FIX RptSeq per symbol, or a multicast channel seq).
 *
 * <p>Venues differ in whether a snapshot carries the sequence of the last incremental it includes
 * or the next one; {@link #reset(long)} takes "the next expected" so the adapter decides.
 */
public final class SequenceTracker {

    public enum Result {
        /** Exactly the expected sequence. */
        OK,
        /** Higher than expected: messages were lost, book must be recovered. */
        GAP,
        /** Lower than expected: duplicate / replayed message, ignore it. */
        DUPLICATE,
        /** First message since reset when the tracker doesn't know what to expect yet. */
        FIRST
    }

    private long expected = -1;
    private long lastGapFrom;
    private long lastGapTo;
    private long gaps;

    public Result onSequence(long seq) {
        if (expected < 0) {
            expected = seq + 1;
            return Result.FIRST;
        }
        if (seq == expected) {
            expected++;
            return Result.OK;
        }
        if (seq < expected) {
            return Result.DUPLICATE;
        }
        lastGapFrom = expected;
        lastGapTo = seq - 1;
        gaps++;
        expected = seq + 1;
        return Result.GAP;
    }

    /** Next expected sequence after a snapshot; -1 = learn from the next message. */
    public void reset(long nextExpected) {
        expected = nextExpected;
    }

    public long expected() {
        return expected;
    }

    public long gaps() {
        return gaps;
    }

    /** "expected 104 got 106" style text for the last gap, for SourceStatus reasons. */
    public String lastGapText() {
        return "missing " + lastGapFrom + (lastGapTo > lastGapFrom ? ".." + lastGapTo : "");
    }
}
