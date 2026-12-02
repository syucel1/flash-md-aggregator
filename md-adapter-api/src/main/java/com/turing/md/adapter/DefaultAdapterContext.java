package com.turing.md.adapter;

import com.turing.md.common.time.EpochClock;

public record DefaultAdapterContext(RawEventWriter writer, EpochClock clock, SymbolMapper symbols, VenueConfig config,
                                    SubscriptionSet subscriptions) implements AdapterContext {
}
