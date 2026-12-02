package com.turing.md.adapter;

/**
 * Implemented once per venue (design doc 02 §3). Runs in its own process, on its own I/O thread.
 *
 * <p>An adapter owns the venue session, subscriptions, protocol decoding, venue sequence/gap
 * detection and snapshot recovery. It writes venue-decoded {@code RawMdEvent}s through
 * {@link AdapterContext#writer()} and never interprets prices, dates or liquidity semantics;
 * that is the normaliser's job.
 */
public interface VenueAdapter extends AutoCloseable {

    int venueId();

    String venueName();

    /** Connect, log on, subscribe to {@code ctx.subscriptions()}. Returns once the connection attempt is started. */
    void start(AdapterContext ctx);

    /** New desired subscription set; the adapter subscribes/unsubscribes the difference without reconnecting. */
    void onSubscriptionChange(SubscriptionSet desired);

    AdapterHealth health();

    @Override
    void close();
}
