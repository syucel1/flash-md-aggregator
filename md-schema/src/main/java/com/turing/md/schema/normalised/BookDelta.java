package com.turing.md.schema.normalised;

import com.turing.md.common.BookAction;
import com.turing.md.common.Side;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/** Incremental change to one entry of a source book. For MBP feeds entryId == price. */
public final class BookDelta extends NormalisedEvent {

    private BookAction action = BookAction.NEW;
    private Side side = Side.BID;
    private long entryId;
    private long price;
    private long qty;

    @Override
    public int typeId() {
        return MessageTypes.BOOK_DELTA;
    }

    public BookDelta set(BookAction a, Side s, long id, long px, long q) {
        this.action = a;
        this.side = s;
        this.entryId = id;
        this.price = px;
        this.qty = q;
        return this;
    }

    public BookAction action() {
        return action;
    }

    public Side side() {
        return side;
    }

    public long entryId() {
        return entryId;
    }

    public long price() {
        return price;
    }

    public long qty() {
        return qty;
    }

    @Override
    protected void encodeBody(BinaryOut out) {
        out.writeByte(action.code());
        out.writeByte(side.code());
        out.writeLong(entryId);
        out.writeLong(price);
        out.writeLong(qty);
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        action = BookAction.fromCode(in.readByte());
        side = Side.fromCode(in.readByte());
        entryId = in.readLong();
        price = in.readLong();
        qty = in.readLong();
    }

    @Override
    protected void resetBody() {
        action = BookAction.NEW;
        side = Side.BID;
        entryId = 0;
        price = 0;
        qty = 0;
    }

    @Override
    protected String bodyToString() {
        return action + " " + side + " id=" + entryId + " px=" + price + " qty=" + qty;
    }
}
