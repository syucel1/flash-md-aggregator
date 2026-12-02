package com.turing.md.transport;

/**
 * Side table of "a full snapshot cycle starts here" positions for a stream. The engine records
 * the position of the first AggBookSnapshot of each cycle (one per instrument, every
 * snapshotIntervalMs); a reader starting there has seen every instrument after one cycle.
 */
public interface SnapshotIndex extends AutoCloseable {

    void record(long position);

    /** Most recent recorded position, or -1 if none. */
    long latest();

    @Override
    void close();
}
