package com.turing.md.schema.normalised;

import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/** Venue trade tick, where the venue publishes one. Optional; not used by the book logic. */
public final class TradePrint extends NormalisedEvent {

    public static final int AGGRESSOR_UNKNOWN = -1;

    private long price;
    private long qty;
    /** Side code of the aggressor, or {@link #AGGRESSOR_UNKNOWN}. */
    private int aggressorSide = AGGRESSOR_UNKNOWN;

    @Override
    public int typeId() {
        return MessageTypes.TRADE_PRINT;
    }

    public TradePrint set(long px, long q, int aggressor) {
        this.price = px;
        this.qty = q;
        this.aggressorSide = aggressor;
        return this;
    }

    public long price() {
        return price;
    }

    public long qty() {
        return qty;
    }

    public int aggressorSide() {
        return aggressorSide;
    }

    @Override
    protected void encodeBody(BinaryOut out) {
        out.writeLong(price);
        out.writeLong(qty);
        out.writeByte(aggressorSide);
    }

    @Override
    protected void decodeBody(BinaryIn in, int version) {
        price = in.readLong();
        qty = in.readLong();
        aggressorSide = in.readByte();
    }

    @Override
    protected void resetBody() {
        price = 0;
        qty = 0;
        aggressorSide = AGGRESSOR_UNKNOWN;
    }
}
