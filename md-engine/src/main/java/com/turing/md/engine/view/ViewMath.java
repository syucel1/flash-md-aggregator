package com.turing.md.engine.view;

import com.turing.md.common.Prices;
import com.turing.md.common.Side;

import java.math.RoundingMode;
import java.util.Arrays;

/**
 * The three price-for-size views of design doc 03 §4 over a {@link SideLiquidity}. Static and
 * allocation free; results go into caller-owned holders.
 *
 * <p>Side semantics: on the bid side the trader is selling, on the ask side buying. VWAPs are
 * rounded against the trader - down when selling, up when buying - so a published number is never
 * better than what the book holds.
 */
public final class ViewMath {

    private ViewMath() {
    }

    /** VWAP result: NULL vwap when nothing at all can be filled. */
    public static final class Fill {
        public long vwap = Prices.NULL;
        public long worst = Prices.NULL;
        public long filled;

        void reset() {
            vwap = Prices.NULL;
            worst = Prices.NULL;
            filled = 0;
        }
    }

    /** Best and second best single FA ticket for a size. */
    public static final class FaBest {
        public long price = Prices.NULL;
        public int source;
        public long price2 = Prices.NULL;
        public int source2;

        void reset() {
            price = Prices.NULL;
            source = 0;
            price2 = Prices.NULL;
            source2 = 0;
        }
    }

    /** Combined result plus allocation (source, qty, price) entries. */
    public static final class Combined {
        public final Fill fill = new Fill();
        public int allocCount;
        public int[] allocSource = new int[32];
        public long[] allocQty = new long[32];
        public long[] allocPx = new long[32];
        // scratch, per FA candidate
        int[] faRung = new int[16];
        long[] faAlloc = new long[16];

        void reset(int candidates) {
            fill.reset();
            allocCount = 0;
            if (faRung.length < candidates) {
                faRung = new int[candidates * 2];
                faAlloc = new long[candidates * 2];
            }
            for (int c = 0; c < candidates; c++) {
                faRung[c] = -1;
                faAlloc[c] = 0;
            }
        }

        void allocate(int source, long qty, long px) {
            for (int i = 0; i < allocCount; i++) {
                if (allocSource[i] == source && allocPx[i] == px) {
                    allocQty[i] += qty;
                    return;
                }
            }
            if (allocCount == allocSource.length) {
                int cap = allocCount * 2;
                allocSource = Arrays.copyOf(allocSource, cap);
                allocQty = Arrays.copyOf(allocQty, cap);
                allocPx = Arrays.copyOf(allocPx, cap);
            }
            allocSource[allocCount] = source;
            allocQty[allocCount] = qty;
            allocPx[allocCount] = px;
            allocCount++;
        }
    }

    // ------------------------------------------------------------------ sweep

    /** Walks sweepable chunks best first until {@code qty} is filled. */
    public static void sweep(SideLiquidity l, long qty, Fill out) {
        out.reset();
        long left = qty;
        long notional = 0;
        for (int i = 0; i < l.sweepCount && left > 0; i++) {
            long take = Math.min(left, l.sweepQty[i]);
            notional = Math.addExact(notional, Math.multiplyExact(take, l.sweepPx[i]));
            left -= take;
            out.worst = l.sweepPx[i];
        }
        out.filled = qty - left;
        if (left == 0 && out.filled > 0) {
            out.vwap = divide(notional, out.filled, l.side());
        }
    }

    // ------------------------------------------------------------------ full amount

    /** Best two tickets from different candidates that each can take all of {@code qty}. */
    public static void fullAmount(SideLiquidity l, long qty, FaBest out) {
        out.reset();
        Side side = l.side();
        for (int c = 0; c < l.faCount; c++) {
            long px = l.faPriceFor(c, qty);
            if (Prices.isNull(px)) {
                continue;
            }
            int src = l.faSourceFor(c, qty);
            if (Prices.isNull(out.price) || side.isBetter(px, out.price)) {
                out.price2 = out.price;
                out.source2 = out.source;
                out.price = px;
                out.source = src;
            } else if (Prices.isNull(out.price2) || side.isBetter(px, out.price2)) {
                out.price2 = px;
                out.source2 = src;
            }
        }
    }

    // ------------------------------------------------------------------ combined

    /**
     * Greedy marginal cost (doc 03 §4.1): repeatedly take the best priced step - the next sweepable
     * chunk, or the next larger rung of an FA candidate (which replaces that candidate's previous
     * ticket, one ticket per candidate) - until filled. Sweepable wins price ties: it's divisible
     * and doesn't carry last look.
     */
    public static void combined(SideLiquidity l, long qty, Combined out) {
        out.reset(l.faCount);
        Side side = l.side();
        long left = qty;
        int si = 0;
        long siLeft = l.sweepCount > 0 ? l.sweepQty[0] : 0;
        long sweepNotional = 0;
        long sweepFilled = 0;
        while (left > 0) {
            long bestPx = Prices.NULL;
            int bestFa = -1;
            if (si < l.sweepCount) {
                bestPx = l.sweepPx[si];
            }
            for (int c = 0; c < l.faCount; c++) {
                int next = nextRung(l, c, out.faRung[c], out.faAlloc[c]);
                if (next < 0) {
                    continue;
                }
                long px = l.rungPx[next];
                if (Prices.isNull(bestPx) || side.isBetter(px, bestPx)) {
                    bestPx = px;
                    bestFa = c;
                }
            }
            if (Prices.isNull(bestPx)) {
                break;
            }
            if (bestFa < 0) {
                long px = l.sweepPx[si];
                long take = Math.min(left, siLeft);
                sweepNotional = Math.addExact(sweepNotional, Math.multiplyExact(take, px));
                sweepFilled += take;
                out.allocate(l.sweepSource[si], take, px);
                if (Prices.isNull(out.fill.worst) || side.isBetter(out.fill.worst, px)) {
                    out.fill.worst = px;
                }
                left -= take;
                siLeft -= take;
                if (siLeft == 0 && ++si < l.sweepCount) {
                    siLeft = l.sweepQty[si];
                }
            } else {
                int r = nextRung(l, bestFa, out.faRung[bestFa], out.faAlloc[bestFa]);
                long ticket = Math.min(l.rungSize[r], out.faAlloc[bestFa] + left);
                left -= ticket - out.faAlloc[bestFa];
                out.faRung[bestFa] = r;
                out.faAlloc[bestFa] = ticket;
            }
        }
        // totals: sweep chunks + one ticket per FA candidate at its final rung's price
        long notional = sweepNotional;
        long filled = sweepFilled;
        for (int c = 0; c < l.faCount; c++) {
            int r = out.faRung[c];
            if (r < 0) {
                continue;
            }
            long px = l.rungPx[r];
            notional = Math.addExact(notional, Math.multiplyExact(out.faAlloc[c], px));
            filled += out.faAlloc[c];
            out.allocate(l.rungSource[r], out.faAlloc[c], px);
            if (Prices.isNull(out.fill.worst) || side.isBetter(out.fill.worst, px)) {
                out.fill.worst = px;
            }
        }
        out.fill.filled = filled;
        if (left == 0 && filled > 0) {
            out.fill.vwap = divide(notional, filled, side);
        }
    }

    /** Next rung of candidate c bigger than its current allocation, -1 if none. */
    private static int nextRung(SideLiquidity l, int c, int current, long allocated) {
        int from = current < 0 ? l.rungStart[c] : current + 1;
        int to = l.rungStart[c] + l.rungCount[c];
        for (int i = from; i < to; i++) {
            if (l.rungSize[i] > allocated) {
                return i;
            }
        }
        return -1;
    }

    private static long divide(long notional, long qty, Side side) {
        return Prices.divide(notional, qty, side == Side.BID ? RoundingMode.FLOOR : RoundingMode.CEILING);
    }
}
