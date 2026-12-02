package com.turing.md.schema.normalised;

import com.turing.md.common.SourceState;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/** Source health change. header.instrument is NONE when it applies to all instruments of the source. */
public final class SourceStatus extends NormalisedEvent {

    private SourceState state = SourceState.UNKNOWN;
    private final StringBuilder reason = new StringBuilder(64);

    @Override
    public int typeId() {
        return MessageTypes.SOURCE_STATUS;
    }

    public SourceState state() {
        return state;
    }

    public SourceStatus state(SourceState s) {
        this.state = s;
        return this;
    }

    public CharSequence reason() {
        return reason;
    }

    public SourceStatus reason(CharSequence r) {
        reason.setLength(0);
        if (r != null) {
            reason.append(r);
        }
        return this;
    }

    @Override
    protected void encodeBody(BinaryOut out) {
        out.writeByte(state.code());
        out.writeAscii(reason);
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        state = SourceState.fromCode(in.readByte());
        in.readAscii(reason);
    }

    @Override
    protected void resetBody() {
        state = SourceState.UNKNOWN;
        reason.setLength(0);
    }

    @Override
    protected String bodyToString() {
        return state + " '" + reason + "'";
    }
}
