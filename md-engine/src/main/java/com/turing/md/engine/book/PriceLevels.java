package com.turing.md.engine.book;

import com.turing.md.common.Side;

import java.util.Arrays;

/**
 * One side of a depth book: price levels sorted best first, each with total qty and entry count.
 * Sorted primitive arrays: with L &lt;= ~50 levels a binary search + arraycopy beats any tree, and
 * there's nothing to garbage collect.
 */
public final class PriceLevels {

    private final Side side;
    private int count;
    private long[] price = new long[32];
    private long[] qty = new long[32];
    private int[] entries = new int[32];

    public PriceLevels(Side side) {
        this.side = side;
    }

    public Side side() {
        return side;
    }

    /** Index of {@code px}, or {@code -(insertionPoint) - 1}. */
    public int find(long px) {
        int lo = 0;
        int hi = count - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            int c = side.compare(price[mid], px);
            if (c < 0) {
                lo = mid + 1;
            } else if (c > 0) {
                hi = mid - 1;
            } else {
                return mid;
            }
        }
        return -(lo + 1);
    }

    /** Adds {@code q} at {@code px} (one more entry at that level). */
    public void add(long px, long q) {
        int i = find(px);
        if (i >= 0) {
            qty[i] += q;
            entries[i]++;
            return;
        }
        int at = -i - 1;
        ensure(count + 1);
        System.arraycopy(price, at, price, at + 1, count - at);
        System.arraycopy(qty, at, qty, at + 1, count - at);
        System.arraycopy(entries, at, entries, at + 1, count - at);
        price[at] = px;
        qty[at] = q;
        entries[at] = 1;
        count++;
    }

    /** Removes one entry of size {@code q} at {@code px}; drops the level when its last entry goes. */
    public void remove(long px, long q) {
        int i = find(px);
        if (i < 0) {
            throw new IllegalStateException(side + " level " + px + " not in book");
        }
        qty[i] -= q;
        if (--entries[i] <= 0) {
            System.arraycopy(price, i + 1, price, i, count - i - 1);
            System.arraycopy(qty, i + 1, qty, i, count - i - 1);
            System.arraycopy(entries, i + 1, entries, i, count - i - 1);
            count--;
        }
    }

    /** Changes the qty of one entry at {@code px} by {@code diff} (same entry, size change only). */
    public void adjust(long px, long diff) {
        int i = find(px);
        if (i < 0) {
            throw new IllegalStateException(side + " level " + px + " not in book");
        }
        qty[i] += diff;
    }

    private void ensure(int n) {
        if (price.length < n) {
            int cap = Math.max(n, price.length << 1);
            price = Arrays.copyOf(price, cap);
            qty = Arrays.copyOf(qty, cap);
            entries = Arrays.copyOf(entries, cap);
        }
    }

    public void clear() {
        count = 0;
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

    public int entries(int i) {
        return entries[i];
    }

    public long best() {
        return count == 0 ? Long.MIN_VALUE : price[0];
    }
}
