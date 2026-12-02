package com.turing.md.schema.normalised;

import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/** One side of a quote ladder: rungs of (size, price), sorted by size ascending. */
public final class LadderRungs {

    public static final int MAX_RUNGS = 32;

    private int count;
    private final long[] size = new long[MAX_RUNGS];
    private final long[] price = new long[MAX_RUNGS];

    public LadderRungs add(long sz, long px) {
        if (count == MAX_RUNGS) {
            throw new IllegalStateException("too many rungs, max " + MAX_RUNGS);
        }
        size[count] = sz;
        price[count] = px;
        count++;
        return this;
    }

    public int count() {
        return count;
    }

    public long size(int i) {
        return size[i];
    }

    public long price(int i) {
        return price[i];
    }

    public long maxSize() {
        long m = 0;
        for (int i = 0; i < count; i++) {
            m = Math.max(m, size[i]);
        }
        return m;
    }

    public void clear() {
        count = 0;
    }

    void encode(BinaryOut out) {
        out.writeByte(count);
        for (int i = 0; i < count; i++) {
            out.writeLong(size[i]);
            out.writeLong(price[i]);
        }
    }

    void decode(BinaryIn in) {
        int n = in.readByte() & 0xFF;
        if (n > MAX_RUNGS) {
            throw new IllegalStateException("rung count " + n + " > " + MAX_RUNGS);
        }
        for (int i = 0; i < n; i++) {
            size[i] = in.readLong();
            price[i] = in.readLong();
        }
        count = n;
    }

    public void copyFrom(LadderRungs o) {
        System.arraycopy(o.size, 0, size, 0, o.count);
        System.arraycopy(o.price, 0, price, 0, o.count);
        count = o.count;
    }
}
