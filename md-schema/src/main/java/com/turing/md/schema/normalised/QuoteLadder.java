package com.turing.md.schema.normalised;

import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * Complete replacement of one LP's streamed ladder for an instrument (typical bank / multi-bank
 * platform stream). Never merged incrementally, see design doc 02 §4.2.
 *
 * <p>v2 adds the forward attributes of design doc 01 §5: rung prices are always outrights, and
 * {@code tenorCode}, {@code spotRef} and the top rung's points travel alongside for display and
 * for the forward curve. All of them are optional ({@link Prices#NULL} / empty) for spot.
 */
public final class QuoteLadder extends NormalisedEvent {

    private long quoteId;
    private long expiryNs;
    private final LadderRungs bids = new LadderRungs();
    private final LadderRungs asks = new LadderRungs();
    private final StringBuilder tenorCode = new StringBuilder(8);
    private long spotRef = Prices.NULL;
    private long bidPoints = Prices.NULL;
    private long askPoints = Prices.NULL;

    @Override
    public int typeId() {
        return MessageTypes.QUOTE_LADDER;
    }

    @Override
    public int schemaVersion() {
        return 2;
    }

    /** "1M", "SN", "BROKEN"... as the venue's tenor was resolved; empty for spot. */
    public CharSequence tenorCode() {
        return tenorCode;
    }

    public QuoteLadder tenorCode(CharSequence v) {
        tenorCode.setLength(0);
        tenorCode.append(v);
        return this;
    }

    /** Spot the outright was built from (venue's, scaled), {@link Prices#NULL} if unknown. */
    public long spotRef() {
        return spotRef;
    }

    public QuoteLadder spotRef(long v) {
        spotRef = v;
        return this;
    }

    /** Points of the smallest bid / ask rung (outright - spotRef), {@link Prices#NULL} if unknown. */
    public long bidPoints() {
        return bidPoints;
    }

    public long askPoints() {
        return askPoints;
    }

    public QuoteLadder points(long bid, long ask) {
        bidPoints = bid;
        askPoints = ask;
        return this;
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
        out.writeAscii(tenorCode);
        out.writeLong(spotRef);
        out.writeLong(bidPoints);
        out.writeLong(askPoints);
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        quoteId = in.readLong();
        expiryNs = in.readLong();
        bids.decode(in);
        asks.decode(in);
        if (version >= 2) {
            in.readAscii(tenorCode);
            spotRef = in.readLong();
            bidPoints = in.readLong();
            askPoints = in.readLong();
        } else {
            tenorCode.setLength(0);
            spotRef = Prices.NULL;
            bidPoints = Prices.NULL;
            askPoints = Prices.NULL;
        }
    }

    @Override
    protected void resetBody() {
        quoteId = 0;
        expiryNs = 0;
        bids.clear();
        asks.clear();
        tenorCode.setLength(0);
        spotRef = Prices.NULL;
        bidPoints = Prices.NULL;
        askPoints = Prices.NULL;
    }

    @Override
    protected String bodyToString() {
        return "quoteId=" + quoteId + " bidRungs=" + bids.count() + " askRungs=" + asks.count()
                + (tenorCode.length() > 0 ? " tenor=" + tenorCode : "");
    }
}
