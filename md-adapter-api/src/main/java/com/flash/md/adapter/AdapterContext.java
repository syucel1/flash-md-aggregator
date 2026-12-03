package com.flash.md.adapter;

import com.flash.md.common.time.EpochClock;

/** What the framework hands an adapter at start. */
public interface AdapterContext {

    RawEventWriter writer();

    /** tsRecv source. */
    EpochClock clock();

    SymbolMapper symbols();

    VenueConfig config();

    SubscriptionSet subscriptions();
}
