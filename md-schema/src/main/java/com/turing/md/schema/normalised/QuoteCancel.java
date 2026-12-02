package com.turing.md.schema.normalised;

import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/** LP withdrew its stream for an instrument (or the quote expired). */
public final class QuoteCancel extends NormalisedEvent {

    public static final int REASON_WITHDRAWN = 0;
    public static final int REASON_EXPIRED = 1;
    public static final int REASON_EMPTY_LADDER = 2;
    public static final int REASON_SOURCE_DOWN = 3;

    private long quoteId;
    private int reason;

    @Override
    public int typeId() {
        return MessageTypes.QUOTE_CANCEL;
    }

    public long quoteId() {
        return quoteId;
    }

    public QuoteCancel quoteId(long v) {
        this.quoteId = v;
        return this;
    }

    public int reason() {
        return reason;
    }

    public QuoteCancel reason(int v) {
        this.reason = v;
        return this;
    }

    @Override
    protected void encodeBody(BinaryOut out) {
        out.writeLong(quoteId);
        out.writeByte(reason);
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        quoteId = in.readLong();
        reason = in.readByte();
    }

    @Override
    protected void resetBody() {
        quoteId = 0;
        reason = 0;
    }
}
