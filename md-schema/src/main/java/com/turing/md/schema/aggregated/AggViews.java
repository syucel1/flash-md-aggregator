package com.turing.md.schema.aggregated;

import com.turing.md.common.Prices;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

import java.util.Arrays;

/**
 * Price-for-size views of one instrument (design doc 03 §4), per configured size band:
 * <ul>
 *   <li><b>sweep</b>: VWAP / worst price / fillable qty walking sweepable liquidity</li>
 *   <li><b>fa</b>: best and second best single full amount source with a rung of at least the band</li>
 *   <li><b>combined</b>: best estimate using everything (sweepable split freely, one ticket per FA
 *       source), optionally with its allocation</li>
 * </ul>
 * Bid side = what a seller gets, ask side = what a buyer pays; VWAPs are rounded against the
 * trader. Unknown values are {@link Prices#NULL}, unknown sources 0.
 *
 * <p>Published on the same md.aggregated stream as the books but with its own {@code viewSeq};
 * {@code bookSeq} is the shardSeq of the book update it was computed from. Books' sequence (and so
 * every existing consumer's gap detection) is untouched.
 */
public final class AggViews implements MdMessage {

    public static final int FLAG_SNAPSHOT = 1;
    public static final int MAX_BANDS = 16;

    /** Per band, per side values. Side index 0 = bid, 1 = ask. */
    private static final int F_SWEEP_VWAP = 0;
    private static final int F_SWEEP_WORST = 1;
    private static final int F_SWEEP_FILLED = 2;
    private static final int F_FA_PX = 3;
    private static final int F_FA_PX2 = 4;
    private static final int F_COMB_VWAP = 5;
    private static final int F_COMB_WORST = 6;
    private static final int F_COMB_FILLED = 7;
    private static final int LONGS = 8;

    private int shardId;
    private long viewSeq;
    private long bookSeq;
    private long instrument;
    private long tsAgg;
    private int flags;
    private int bandCount;
    private final long[] size = new long[MAX_BANDS];
    private final long[] values = new long[MAX_BANDS * 2 * LONGS];
    private final int[] faSource = new int[MAX_BANDS * 2];
    private final int[] faSource2 = new int[MAX_BANDS * 2];

    private int allocCount;
    private byte[] allocBand = new byte[32];
    private byte[] allocSide = new byte[32];
    private int[] allocSource = new int[32];
    private long[] allocQty = new long[32];
    private long[] allocPrice = new long[32];

    @Override
    public int typeId() {
        return MessageTypes.AGG_VIEWS;
    }

    @Override
    public int schemaVersion() {
        return 1;
    }

    // ------------------------------------------------------------------ building

    public AggViews header(int shard, long vSeq, long bSeq, long inst, long ts, int fl) {
        this.shardId = shard;
        this.viewSeq = vSeq;
        this.bookSeq = bSeq;
        this.instrument = inst;
        this.tsAgg = ts;
        this.flags = fl;
        return this;
    }

    /** Adds a band with every value unknown; returns its index. */
    public int addBand(long bandSize) {
        if (bandCount == MAX_BANDS) {
            throw new IllegalStateException("more than " + MAX_BANDS + " size bands");
        }
        int b = bandCount++;
        size[b] = bandSize;
        Arrays.fill(values, b * 2 * LONGS, (b + 1) * 2 * LONGS, Prices.NULL);
        faSource[b * 2] = 0;
        faSource[b * 2 + 1] = 0;
        faSource2[b * 2] = 0;
        faSource2[b * 2 + 1] = 0;
        return b;
    }

    private int at(int band, int side, int field) {
        return (band * 2 + side) * LONGS + field;
    }

    public AggViews sweep(int band, int side, long vwap, long worst, long filled) {
        values[at(band, side, F_SWEEP_VWAP)] = vwap;
        values[at(band, side, F_SWEEP_WORST)] = worst;
        values[at(band, side, F_SWEEP_FILLED)] = filled;
        return this;
    }

    public AggViews fa(int band, int side, long px, int source, long px2, int source2) {
        values[at(band, side, F_FA_PX)] = px;
        values[at(band, side, F_FA_PX2)] = px2;
        faSource[band * 2 + side] = source;
        faSource2[band * 2 + side] = source2;
        return this;
    }

    public AggViews combined(int band, int side, long vwap, long worst, long filled) {
        values[at(band, side, F_COMB_VWAP)] = vwap;
        values[at(band, side, F_COMB_WORST)] = worst;
        values[at(band, side, F_COMB_FILLED)] = filled;
        return this;
    }

    public AggViews addAllocation(int band, int side, int source, long qty, long price) {
        if (allocCount == allocBand.length) {
            int cap = allocCount * 2;
            allocBand = Arrays.copyOf(allocBand, cap);
            allocSide = Arrays.copyOf(allocSide, cap);
            allocSource = Arrays.copyOf(allocSource, cap);
            allocQty = Arrays.copyOf(allocQty, cap);
            allocPrice = Arrays.copyOf(allocPrice, cap);
        }
        int i = allocCount++;
        allocBand[i] = (byte) band;
        allocSide[i] = (byte) side;
        allocSource[i] = source;
        allocQty[i] = qty;
        allocPrice[i] = price;
        return this;
    }

    // ------------------------------------------------------------------ reading

    public int shardId() {
        return shardId;
    }

    public long viewSeq() {
        return viewSeq;
    }

    public long bookSeq() {
        return bookSeq;
    }

    public long instrument() {
        return instrument;
    }

    public long tsAgg() {
        return tsAgg;
    }

    public int flags() {
        return flags;
    }

    public boolean isSnapshot() {
        return (flags & FLAG_SNAPSHOT) != 0;
    }

    public int bandCount() {
        return bandCount;
    }

    public long bandSize(int b) {
        return size[b];
    }

    public long sweepVwap(int b, int side) {
        return values[at(b, side, F_SWEEP_VWAP)];
    }

    public long sweepWorst(int b, int side) {
        return values[at(b, side, F_SWEEP_WORST)];
    }

    public long sweepFilled(int b, int side) {
        return values[at(b, side, F_SWEEP_FILLED)];
    }

    public long faPrice(int b, int side) {
        return values[at(b, side, F_FA_PX)];
    }

    public int faSource(int b, int side) {
        return faSource[b * 2 + side];
    }

    public long faPrice2(int b, int side) {
        return values[at(b, side, F_FA_PX2)];
    }

    public int faSource2(int b, int side) {
        return faSource2[b * 2 + side];
    }

    public long combinedVwap(int b, int side) {
        return values[at(b, side, F_COMB_VWAP)];
    }

    public long combinedWorst(int b, int side) {
        return values[at(b, side, F_COMB_WORST)];
    }

    public long combinedFilled(int b, int side) {
        return values[at(b, side, F_COMB_FILLED)];
    }

    public int allocationCount() {
        return allocCount;
    }

    public int allocBand(int i) {
        return allocBand[i];
    }

    public int allocSide(int i) {
        return allocSide[i];
    }

    public int allocSource(int i) {
        return allocSource[i];
    }

    public long allocQty(int i) {
        return allocQty[i];
    }

    public long allocPrice(int i) {
        return allocPrice[i];
    }

    /** Same view content (ignores sequence numbers, time and flags): used to publish only changes. */
    public boolean sameContentAs(AggViews o) {
        if (o.instrument != instrument || o.bandCount != bandCount || o.allocCount != allocCount) {
            return false;
        }
        int n = bandCount * 2 * LONGS;
        for (int i = 0; i < n; i++) {
            if (values[i] != o.values[i]) {
                return false;
            }
        }
        for (int i = 0; i < bandCount; i++) {
            if (size[i] != o.size[i]) {
                return false;
            }
        }
        for (int i = 0; i < bandCount * 2; i++) {
            if (faSource[i] != o.faSource[i] || faSource2[i] != o.faSource2[i]) {
                return false;
            }
        }
        for (int i = 0; i < allocCount; i++) {
            if (allocBand[i] != o.allocBand[i] || allocSide[i] != o.allocSide[i] || allocSource[i] != o.allocSource[i]
                    || allocQty[i] != o.allocQty[i] || allocPrice[i] != o.allocPrice[i]) {
                return false;
            }
        }
        return true;
    }

    public void copyFrom(AggViews o) {
        header(o.shardId, o.viewSeq, o.bookSeq, o.instrument, o.tsAgg, o.flags);
        bandCount = o.bandCount;
        System.arraycopy(o.size, 0, size, 0, bandCount);
        System.arraycopy(o.values, 0, values, 0, bandCount * 2 * LONGS);
        System.arraycopy(o.faSource, 0, faSource, 0, bandCount * 2);
        System.arraycopy(o.faSource2, 0, faSource2, 0, bandCount * 2);
        allocCount = 0;
        for (int i = 0; i < o.allocCount; i++) {
            addAllocation(o.allocBand[i], o.allocSide[i], o.allocSource[i], o.allocQty[i], o.allocPrice[i]);
        }
    }

    // ------------------------------------------------------------------ codec

    @Override
    public void encode(BinaryOut out) {
        out.writeByte(schemaVersion());
        out.writeByte(shardId);
        out.writeLong(viewSeq);
        out.writeLong(bookSeq);
        out.writeLong(instrument);
        out.writeLong(tsAgg);
        out.writeShort(flags);
        out.writeByte(bandCount);
        for (int b = 0; b < bandCount; b++) {
            out.writeLong(size[b]);
            for (int s = 0; s < 2; s++) {
                for (int f = 0; f < LONGS; f++) {
                    out.writeLong(values[at(b, s, f)]);
                }
                out.writeInt(faSource[b * 2 + s]);
                out.writeInt(faSource2[b * 2 + s]);
            }
        }
        out.writeShort(allocCount);
        for (int i = 0; i < allocCount; i++) {
            out.writeByte(allocBand[i]);
            out.writeByte(allocSide[i]);
            out.writeInt(allocSource[i]);
            out.writeLong(allocQty[i]);
            out.writeLong(allocPrice[i]);
        }
    }

    @Override
    public void decode(BinaryIn in) {
        int version = in.readByte();
        if (version < 1) {
            throw new IllegalStateException("AggViews: bad schema version " + version);
        }
        shardId = in.readByte() & 0xFF;
        viewSeq = in.readLong();
        bookSeq = in.readLong();
        instrument = in.readLong();
        tsAgg = in.readLong();
        flags = in.readUnsignedShort();
        int n = in.readByte() & 0xFF;
        if (n > MAX_BANDS) {
            throw new IllegalStateException("AggViews: " + n + " bands > " + MAX_BANDS);
        }
        bandCount = n;
        for (int b = 0; b < n; b++) {
            size[b] = in.readLong();
            for (int s = 0; s < 2; s++) {
                for (int f = 0; f < LONGS; f++) {
                    values[at(b, s, f)] = in.readLong();
                }
                faSource[b * 2 + s] = in.readInt();
                faSource2[b * 2 + s] = in.readInt();
            }
        }
        int a = in.readUnsignedShort();
        allocCount = 0;
        for (int i = 0; i < a; i++) {
            addAllocation(in.readByte(), in.readByte(), in.readInt(), in.readLong(), in.readLong());
        }
        long left = in.remaining();
        if (left > 0) {
            in.skip(left);
        }
    }

    @Override
    public void reset() {
        header(0, 0, 0, 0, 0, 0);
        bandCount = 0;
        allocCount = 0;
    }

    @Override
    public String toString() {
        return "AggViews[shard=" + shardId + " viewSeq=" + viewSeq + " bookSeq=" + bookSeq + " bands=" + bandCount
                + " allocations=" + allocCount + "]";
    }
}
