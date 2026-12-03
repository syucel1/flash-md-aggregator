package com.turing.md.engine.view;

import com.turing.md.common.Prices;
import com.turing.md.common.Side;

import java.util.Arrays;

/**
 * Eligible liquidity on one side of one instrument, in the two shapes the views care about
 * (design doc 03 §4):
 * <ul>
 *   <li>sweepable chunks: (source, price, qty), divisible, sorted best price first</li>
 *   <li>full amount candidates: one per <em>ticket</em> - a source, or an LP group whose members
 *       may only be dealt once between them (duplicate policy) - each with its rungs sorted by
 *       size; where two members quote the same size the better price wins</li>
 * </ul>
 * Reused between computations: {@link #clear} then add, then {@link #finish}. Grows if it must,
 * so steady state is allocation free.
 */
public final class SideLiquidity {

    // sweepable
    int sweepCount;
    int[] sweepSource = new int[64];
    long[] sweepPx = new long[64];
    long[] sweepQty = new long[64];
    int[] sweepRank = new int[64];

    // full amount: candidate c owns rungs [rungStart[c], rungStart[c] + rungCount[c])
    int faCount;
    long[] faKey = new long[16];
    int[] rungStart = new int[16];
    int[] rungCount = new int[16];
    int rungTotal;
    long[] rungSize = new long[128];
    long[] rungPx = new long[128];
    int[] rungSource = new int[128];

    private Side side = Side.BID;

    public void clear(Side s) {
        side = s;
        sweepCount = 0;
        faCount = 0;
        rungTotal = 0;
    }

    public Side side() {
        return side;
    }

    /** A sweepable price level of one source. {@code rank}: tie-break inside a price, lower first. */
    public void addSweep(int sourceId, long price, long qty, int rank) {
        if (qty <= 0) {
            return;
        }
        if (sweepCount == sweepSource.length) {
            int cap = sweepCount * 2;
            sweepSource = Arrays.copyOf(sweepSource, cap);
            sweepPx = Arrays.copyOf(sweepPx, cap);
            sweepQty = Arrays.copyOf(sweepQty, cap);
            sweepRank = Arrays.copyOf(sweepRank, cap);
        }
        sweepSource[sweepCount] = sourceId;
        sweepPx[sweepCount] = price;
        sweepQty[sweepCount] = qty;
        sweepRank[sweepCount] = rank;
        sweepCount++;
    }

    /**
     * A full amount rung. {@code ticketKey} groups sources that share one ticket (same LP on two
     * venues under MAX / PREFER); use the source id itself for an independent source.
     */
    public void addRung(long ticketKey, int sourceId, long size, long price) {
        if (size <= 0) {
            return;
        }
        int c = candidate(ticketKey);
        // keep each candidate's rungs contiguous: insert at its end, shifting later candidates
        int at = rungStart[c] + rungCount[c];
        // same size already there? keep the better price
        for (int i = rungStart[c]; i < at; i++) {
            if (rungSize[i] == size) {
                if (side.isBetter(price, rungPx[i])) {
                    rungPx[i] = price;
                    rungSource[i] = sourceId;
                }
                return;
            }
        }
        ensureRungs(rungTotal + 1);
        System.arraycopy(rungSize, at, rungSize, at + 1, rungTotal - at);
        System.arraycopy(rungPx, at, rungPx, at + 1, rungTotal - at);
        System.arraycopy(rungSource, at, rungSource, at + 1, rungTotal - at);
        rungSize[at] = size;
        rungPx[at] = price;
        rungSource[at] = sourceId;
        rungTotal++;
        rungCount[c]++;
        for (int o = c + 1; o < faCount; o++) {
            rungStart[o]++;
        }
    }

    private int candidate(long key) {
        for (int c = 0; c < faCount; c++) {
            if (faKey[c] == key) {
                return c;
            }
        }
        if (faCount == faKey.length) {
            int cap = faCount * 2;
            faKey = Arrays.copyOf(faKey, cap);
            rungStart = Arrays.copyOf(rungStart, cap);
            rungCount = Arrays.copyOf(rungCount, cap);
        }
        faKey[faCount] = key;
        rungStart[faCount] = rungTotal;
        rungCount[faCount] = 0;
        return faCount++;
    }

    private void ensureRungs(int n) {
        if (rungSize.length < n) {
            int cap = Math.max(n, rungSize.length * 2);
            rungSize = Arrays.copyOf(rungSize, cap);
            rungPx = Arrays.copyOf(rungPx, cap);
            rungSource = Arrays.copyOf(rungSource, cap);
        }
    }

    /** Sorts sweepable chunks best price first (rank, then source id, on ties) and rungs by size. */
    public void finish() {
        // insertion sorts: a handful of sources x levels
        for (int i = 1; i < sweepCount; i++) {
            int s = sweepSource[i];
            long p = sweepPx[i];
            long q = sweepQty[i];
            int r = sweepRank[i];
            int j = i - 1;
            while (j >= 0 && sweepAfter(j, p, r, s)) {
                sweepSource[j + 1] = sweepSource[j];
                sweepPx[j + 1] = sweepPx[j];
                sweepQty[j + 1] = sweepQty[j];
                sweepRank[j + 1] = sweepRank[j];
                j--;
            }
            sweepSource[j + 1] = s;
            sweepPx[j + 1] = p;
            sweepQty[j + 1] = q;
            sweepRank[j + 1] = r;
        }
        for (int c = 0; c < faCount; c++) {
            int from = rungStart[c];
            int to = from + rungCount[c];
            for (int i = from + 1; i < to; i++) {
                long sz = rungSize[i];
                long px = rungPx[i];
                int src = rungSource[i];
                int j = i - 1;
                while (j >= from && rungSize[j] > sz) {
                    rungSize[j + 1] = rungSize[j];
                    rungPx[j + 1] = rungPx[j];
                    rungSource[j + 1] = rungSource[j];
                    j--;
                }
                rungSize[j + 1] = sz;
                rungPx[j + 1] = px;
                rungSource[j + 1] = src;
            }
        }
    }

    /** Should chunk j come after (p, r, s)? */
    private boolean sweepAfter(int j, long p, int r, int s) {
        if (sweepPx[j] != p) {
            return side.isBetter(p, sweepPx[j]);
        }
        if (sweepRank[j] != r) {
            return r < sweepRank[j];
        }
        return s < sweepSource[j];
    }

    public int sweepCount() {
        return sweepCount;
    }

    public int faCount() {
        return faCount;
    }

    public boolean isEmpty() {
        return sweepCount == 0 && faCount == 0;
    }

    /** Price of the smallest rung of candidate c that can take {@code qty}, NULL if none can. */
    long faPriceFor(int c, long qty) {
        int from = rungStart[c];
        int to = from + rungCount[c];
        for (int i = from; i < to; i++) {
            if (rungSize[i] >= qty) {
                return rungPx[i];
            }
        }
        return Prices.NULL;
    }

    /** Source of that rung (0 if none). */
    int faSourceFor(int c, long qty) {
        int from = rungStart[c];
        int to = from + rungCount[c];
        for (int i = from; i < to; i++) {
            if (rungSize[i] >= qty) {
                return rungSource[i];
            }
        }
        return 0;
    }
}
