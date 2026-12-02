package com.turing.md.schema.normalised;

import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * Liveness per adapter, and the engine's only notion of "now": timers (staleness, snapshot
 * cadence) are driven by header.tsNorm of heartbeats and events, never by the wall clock,
 * which is what keeps replays deterministic (design doc 01 §6).
 */
public final class Heartbeat extends NormalisedEvent {

    @Override
    public int typeId() {
        return MessageTypes.HEARTBEAT;
    }

    @Override
    protected void encodeBody(BinaryOut out) {
        // header only
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        // header only
    }

    @Override
    protected void resetBody() {
        // nothing
    }
}
