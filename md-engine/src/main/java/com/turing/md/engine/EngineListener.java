package com.turing.md.engine;

import com.turing.md.common.SourceState;

/**
 * Operational events from a shard, for logging / alerting (design doc 05 §6). Called on the shard
 * thread: implementations must be quick and must not block. Default methods do nothing.
 */
public interface EngineListener {

    EngineListener NONE = new EngineListener() {
    };

    /** The aggregated book has been crossed (or locked) for longer than {@code crossAlertMs}. Fired once per episode. */
    default void onCrossedTooLong(long instrument, long bestBid, long bestAsk, long crossedForNanos) {
    }

    /** A crossed episode ended. */
    default void onUncrossed(long instrument, long crossedForNanos) {
    }

    default void onSourceStateChange(long instrument, int sourceId, SourceState from, SourceState to) {
    }

    default void onInstrumentHalted(long instrument, int sourceId, boolean halted) {
    }
}
