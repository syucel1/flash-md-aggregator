package com.turing.md.schema.normalised;

import com.turing.md.common.InstrumentState;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/** Venue level halt / close of an instrument. */
public final class InstrumentStatus extends NormalisedEvent {

    private InstrumentState state = InstrumentState.OPEN;

    @Override
    public int typeId() {
        return MessageTypes.INSTRUMENT_STATUS;
    }

    public InstrumentState state() {
        return state;
    }

    public InstrumentStatus state(InstrumentState s) {
        this.state = s;
        return this;
    }

    @Override
    protected void encodeBody(BinaryOut out) {
        out.writeByte(state.code());
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        state = InstrumentState.fromCode(in.readByte());
    }

    @Override
    protected void resetBody() {
        state = InstrumentState.OPEN;
    }
}
