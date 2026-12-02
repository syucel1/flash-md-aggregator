package com.turing.md.schema.normalised;

import com.turing.md.common.Side;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * Full replacement of one source's book for one instrument. May be split over several messages
 * (SNAPSHOT_PART / SNAPSHOT_LAST flags) for venues that page their snapshots.
 */
public final class BookSnapshot extends NormalisedEvent {

    private final BookEntries bids = new BookEntries();
    private final BookEntries asks = new BookEntries();

    @Override
    public int typeId() {
        return MessageTypes.BOOK_SNAPSHOT;
    }

    public BookEntries bids() {
        return bids;
    }

    public BookEntries asks() {
        return asks;
    }

    public BookEntries side(Side side) {
        return side == Side.BID ? bids : asks;
    }

    @Override
    protected void encodeBody(BinaryOut out) {
        bids.encode(out);
        asks.encode(out);
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        bids.decode(in);
        asks.decode(in);
    }

    @Override
    protected void resetBody() {
        bids.clear();
        asks.clear();
    }

    public void copyFrom(BookSnapshot o) {
        header.copyFrom(o.header);
        bids.copyFrom(o.bids);
        asks.copyFrom(o.asks);
    }

    @Override
    protected String bodyToString() {
        return "bids=" + bids.count() + " asks=" + asks.count();
    }
}
