package com.turing.md.transport;

/** Pull-based subscription. Not thread safe: poll it from one thread. */
public interface MdSubscription extends AutoCloseable {

    String stream();

    /** Delivers at most {@code limit} messages to the handler. Returns how many were delivered (0 = nothing new). */
    int poll(int limit);

    /** Position of the last delivered message, or -1. */
    long position();

    /**
     * Unknown message types (written by a newer build) are skipped, counted here, and never fail
     * the subscription.
     */
    long skippedUnknown();

    @Override
    void close();
}
