package com.turing.md.schema.normalised;

import com.turing.md.common.Side;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * Complete replacement of one LP's streamed ladder for an instrument (typical bank / multi-bank
 * platform stream). Never merged incrementally, see design doc 02 §4.2.
 */
public final class QuoteLadder extends NormalisedEvent {

    private long quoteId;
    private long expiryNs;
    private final LadderRungs bids = new LadderRungs();
    private final LadderRungs asks = new LadderRungs();

    @Override
    public int typeId() {
        return MessageTypes.QUOTE_LADDER;
    }

    public long quoteId() {
        return quoteId;
    }

    public QuoteLadder quoteId(long v) {
        this.quoteId = v;
        return this;
    }

    /** Epoch nanos after which the quote must be dropped; 0 = no explicit expiry (staleness applies). */
    public long expiryNs() {
        return expiryNs;
    }

    public QuoteLadder expiryNs(long v) {
        this.expiryNs = v;
        return this;
    }

    public LadderRungs bids() {
        return bids;
    }

    public LadderRungs asks() {
        return asks;
    }

    public LadderRungs side(Side side) {
        return side == Side.BID ? bids : asks;
    }

    public boolean isEmpty() {
        return bids.count() == 0 && asks.count() == 0;
    }

    @Override
    protected void encodeBody(BinaryOut out) {
        out.writeLong(quoteId);
        out.writeLong(expiryNs);
        bids.encode(out);
        asks.encode(out);
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        quoteId = in.readLong();
        expiryNs = in.readLong();
        bids.decode(in);
        asks.decode(in);
    }

    @Override
    protected void resetBody() {
        quoteId = 0;
        expiryNs = 0;
        bids.clear();
        asks.clear();
    }

    @Override
    protected String bodyToString() {
        return "quoteId=" + quoteId + " bidRungs=" + bids.count() + " askRungs=" + asks.count();
    }
}
