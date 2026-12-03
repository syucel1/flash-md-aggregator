package com.turing.md.schema.aggregated;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * Common part of {@link AggBookUpdate} and {@link AggBookSnapshot}: an aggregated book (or the
 * changed part of it) for one instrument, published by one engine shard.
 */
public abstract class AggBook implements MdMessage {

    /** Best bid >= best ask across sources; published as information, never "fixed" (doc 03 §7). */
    public static final int FLAG_CROSSED = 1;
    public static final int FLAG_LOCKED = 1 << 1;
    /** Published because a source changed state rather than because of a price update. */
    public static final int FLAG_STATE_CHANGE = 1 << 2;
    /** At least one contributing source has the instrument halted on its venue. */
    public static final int FLAG_HALTED = 1 << 3;

    private int shardId;
    private long shardSeq;
    private long instrument;
    private long tsAgg;
    private long triggerTsRecv;
    private long triggerTsNorm;
    private int triggerSourceId;
    private long bestBid = Prices.NULL;
    private long bestAsk = Prices.NULL;
    private int flags;
    private final AggSide bids = new AggSide();
    private final AggSide asks = new AggSide();

    @Override
    public int schemaVersion() {
        return 1;
    }

    @Override
    public void encode(BinaryOut out) {
        out.writeByte(schemaVersion());
        out.writeShort(shardId);
        out.writeLong(shardSeq);
        out.writeLong(instrument);
        out.writeLong(tsAgg);
        out.writeLong(triggerTsRecv);
        out.writeLong(triggerTsNorm);
        out.writeInt(triggerSourceId);
        out.writeLong(bestBid);
        out.writeLong(bestAsk);
        out.writeShort(flags);
        bids.encode(out);
        asks.encode(out);
    }

    @Override
    public void decode(BinaryIn in) {
        int version = in.readByte();
        if (version < 1) {
            throw new IllegalStateException(getClass().getSimpleName() + ": bad schema version " + version);
        }
        shardId = in.readUnsignedShort();
        shardSeq = in.readLong();
        instrument = in.readLong();
        tsAgg = in.readLong();
        triggerTsRecv = in.readLong();
        triggerTsNorm = in.readLong();
        triggerSourceId = in.readInt();
        bestBid = in.readLong();
        bestAsk = in.readLong();
        flags = in.readUnsignedShort();
        bids.decode(in);
        asks.decode(in);
        long left = in.remaining();
        if (left > 0) {
            in.skip(left);
        }
    }

    @Override
    public void reset() {
        shardId = 0;
        shardSeq = 0;
        instrument = InstrumentKey.NONE;
        tsAgg = 0;
        triggerTsRecv = 0;
        triggerTsNorm = 0;
        triggerSourceId = 0;
        bestBid = Prices.NULL;
        bestAsk = Prices.NULL;
        flags = 0;
        bids.clear();
        asks.clear();
    }

    public int shardId() {
        return shardId;
    }

    public AggBook shardId(int v) {
        shardId = v;
        return this;
    }

    /** Contiguous per shard; consumers use it for gap detection. */
    public long shardSeq() {
        return shardSeq;
    }

    public AggBook shardSeq(long v) {
        shardSeq = v;
        return this;
    }

    public long instrument() {
        return instrument;
    }

    public AggBook instrument(long v) {
        instrument = v;
        return this;
    }

    public long tsAgg() {
        return tsAgg;
    }

    public AggBook tsAgg(long v) {
        tsAgg = v;
        return this;
    }

    public long triggerTsRecv() {
        return triggerTsRecv;
    }

    public long triggerTsNorm() {
        return triggerTsNorm;
    }

    public int triggerSourceId() {
        return triggerSourceId;
    }

    public AggBook trigger(int sourceId, long tsRecv, long tsNorm) {
        triggerSourceId = sourceId;
        triggerTsRecv = tsRecv;
        triggerTsNorm = tsNorm;
        return this;
    }

    public long bestBid() {
        return bestBid;
    }

    public long bestAsk() {
        return bestAsk;
    }

    public AggBook bestPrices(long bid, long ask) {
        bestBid = bid;
        bestAsk = ask;
        return this;
    }

    public int flags() {
        return flags;
    }

    public AggBook flags(int v) {
        flags = v;
        return this;
    }

    public boolean isCrossed() {
        return (flags & FLAG_CROSSED) != 0;
    }

    public AggSide bids() {
        return bids;
    }

    public AggSide asks() {
        return asks;
    }

    public AggSide side(Side s) {
        return s == Side.BID ? bids : asks;
    }

    public void copyFrom(AggBook o) {
        shardId = o.shardId;
        shardSeq = o.shardSeq;
        instrument = o.instrument;
        tsAgg = o.tsAgg;
        triggerTsRecv = o.triggerTsRecv;
        triggerTsNorm = o.triggerTsNorm;
        triggerSourceId = o.triggerSourceId;
        bestBid = o.bestBid;
        bestAsk = o.bestAsk;
        flags = o.flags;
        bids.copyFrom(o.bids);
        asks.copyFrom(o.asks);
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + InstrumentKey.toString(instrument) + " shard=" + shardId + " seq=" + shardSeq
                + " bid=" + bestBid + " ask=" + bestAsk + " bidLevels=" + bids.levelCount() + " askLevels=" + asks.levelCount()
                + (isCrossed() ? " CROSSED" : "") + "]";
    }
}
