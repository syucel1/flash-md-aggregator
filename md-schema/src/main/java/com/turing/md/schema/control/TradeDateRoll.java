package com.turing.md.schema.control;

import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * Published by the normaliser at the 17:00 New York roll. Instruments move to the new spot /
 * tenor value dates on this event; books for value dates that are now in the past are dropped.
 */
public final class TradeDateRoll implements MdMessage {

    private int previousTradeDate;
    private int tradeDate;
    private long tsNorm;

    @Override
    public int typeId() {
        return MessageTypes.TRADE_DATE_ROLL;
    }

    @Override
    public int schemaVersion() {
        return 1;
    }

    @Override
    public void encode(BinaryOut out) {
        out.writeByte(schemaVersion());
        out.writeInt(previousTradeDate);
        out.writeInt(tradeDate);
        out.writeLong(tsNorm);
    }

    @Override
    public void decode(BinaryIn in) {
        in.readByte();
        previousTradeDate = in.readInt();
        tradeDate = in.readInt();
        tsNorm = in.readLong();
        long left = in.remaining();
        if (left > 0) {
            in.skip(left);
        }
    }

    @Override
    public void reset() {
        previousTradeDate = 0;
        tradeDate = 0;
        tsNorm = 0;
    }

    public int previousTradeDate() {
        return previousTradeDate;
    }

    public int tradeDate() {
        return tradeDate;
    }

    public long tsNorm() {
        return tsNorm;
    }

    public TradeDateRoll set(int previous, int current, long ts) {
        this.previousTradeDate = previous;
        this.tradeDate = current;
        this.tsNorm = ts;
        return this;
    }

    @Override
    public String toString() {
        return "TradeDateRoll[" + previousTradeDate + " -> " + tradeDate + "]";
    }
}
