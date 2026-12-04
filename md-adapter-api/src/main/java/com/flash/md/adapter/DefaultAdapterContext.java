package com.flash.md.adapter;

import com.flash.md.common.time.EpochClock;

public record DefaultAdapterContext(RawEventWriter writer, EpochClock clock, SymbolMapper symbols, VenueConfig config,
                                    SubscriptionSet subscriptions) implements AdapterContext {
}
