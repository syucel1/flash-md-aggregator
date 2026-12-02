package com.turing.md.schema.normalised;

import com.turing.md.common.Prices;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

import java.util.Arrays;

/** One side of a book snapshot: (price, qty, entryId) entries, best first. */
public final class BookEntries {

    public static final int MAX_ENTRIES = 1024;

    private int count;
    private long[] price = new long[16];
    private long[] qty = new long[16];
    private long[] entryId = new long[16];

    public BookEntries add(long px, long q, long id) {
        if (count == MAX_ENTRIES) {
            throw new IllegalStateException("too many entries, max " + MAX_ENTRIES);
        }
        ensure(count + 1);
        price[count] = px;
        qty[count] = q;
        entryId[count] = id;
        count++;
        return this;
    }

    /** MBP convenience: entryId = price. */
    public BookEntries addLevel(long px, long q) {
        return add(px, q, px);
    }

    private void ensure(int n) {
        if (price.length < n) {
            int cap = Math.max(n, price.length << 1);
            price = Arrays.copyOf(price, cap);
            qty = Arrays.copyOf(qty, cap);
            entryId = Arrays.copyOf(entryId, cap);
        }
    }

    public int count() {
        return count;
    }

    public long price(int i) {
        return price[i];
    }

    public long qty(int i) {
        return qty[i];
    }

    public long entryId(int i) {
        return entryId[i];
    }

    public void clear() {
        count = 0;
    }

    void encode(BinaryOut out) {
        out.writeShort(count);
        for (int i = 0; i < count; i++) {
            out.writeLong(price[i]);
            out.writeLong(qty[i]);
            out.writeLong(entryId[i]);
        }
    }

    void decode(BinaryIn in) {
        int n = in.readUnsignedShort();
        if (n > MAX_ENTRIES) {
            throw new IllegalStateException("entry count " + n + " > " + MAX_ENTRIES);
        }
        ensure(n);
        for (int i = 0; i < n; i++) {
            price[i] = in.readLong();
            qty[i] = in.readLong();
            entryId[i] = in.readLong();
        }
        count = n;
    }

    public void copyFrom(BookEntries o) {
        ensure(o.count);
        System.arraycopy(o.price, 0, price, 0, o.count);
        System.arraycopy(o.qty, 0, qty, 0, o.count);
        System.arraycopy(o.entryId, 0, entryId, 0, o.count);
        count = o.count;
    }

    String toString(int scale) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            Prices.append(price[i], scale, sb).append('x').append(qty[i]);
        }
        return sb.toString();
    }
}
