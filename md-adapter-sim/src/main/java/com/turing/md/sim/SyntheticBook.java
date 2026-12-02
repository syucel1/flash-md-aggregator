package com.turing.md.sim;

import java.util.Arrays;
import java.util.Random;

/**
 * Market-by-price book that moves like a (very) simplified FX book: a random walk mid, a
 * spread of a few ticks, and sizes that refresh. Deterministic for a given seed so simulator
 * based tests are repeatable.
 *
 * <p>Prices are integer ticks; the venue converts to decimal text with its tick size.
 */
public final class SyntheticBook {

    /** One level change produced by {@link #step()}. */
    public record Change(char action, int side, long priceTicks, long size) {
        public static final char NEW = '0';
        public static final char CHANGE = '1';
        public static final char DELETE = '2';
    }

    private final Random rnd;
    private final int depth;
    private final int spreadTicks;
    private final long[] sizeLadder;

    private long midTicks;
    private final long[] bidPx;
    private final long[] bidSz;
    private final long[] askPx;
    private final long[] askSz;

    public SyntheticBook(long seed, long startMidTicks, int depth, int spreadTicks, long[] sizeLadder) {
        if (depth < 1 || spreadTicks < 1) {
            throw new IllegalArgumentException("depth and spread must be >= 1");
        }
        this.rnd = new Random(seed);
        this.depth = depth;
        this.spreadTicks = spreadTicks;
        this.sizeLadder = sizeLadder.clone();
        this.midTicks = startMidTicks;
        this.bidPx = new long[depth];
        this.bidSz = new long[depth];
        this.askPx = new long[depth];
        this.askSz = new long[depth];
        rebuild();
    }

    private void rebuild() {
        long bestBid = midTicks - spreadTicks / 2;
        long bestAsk = bestBid + spreadTicks;
        for (int i = 0; i < depth; i++) {
            bidPx[i] = bestBid - i;
            askPx[i] = bestAsk + i;
            bidSz[i] = randomSize(i);
            askSz[i] = randomSize(i);
        }
    }

    private long randomSize(int level) {
        // deeper levels tend to be bigger
        int idx = Math.min(sizeLadder.length - 1, rnd.nextInt(Math.min(sizeLadder.length, 2 + level)));
        return sizeLadder[idx];
    }

    /**
     * Advances one tick. Either the mid moves (whole book shifts: deletes + news at the edges)
     * or one level's size changes. Returns the changes in venue order.
     */
    public Change[] step() {
        int r = rnd.nextInt(100);
        if (r < 15) {
            return shift(rnd.nextBoolean() ? 1 : -1);
        }
        int side = rnd.nextInt(2);
        int level = rnd.nextInt(depth);
        long[] sz = side == 0 ? bidSz : askSz;
        long[] px = side == 0 ? bidPx : askPx;
        long newSize = randomSize(level);
        if (newSize == sz[level]) {
            newSize = sizeLadder[(Arrays.binarySearch(sizeLadder, newSize) + 1) % sizeLadder.length];
        }
        sz[level] = newSize;
        return new Change[] {new Change(Change.CHANGE, side, px[level], newSize)};
    }

    private Change[] shift(int dir) {
        Change[] out = new Change[4];
        int n = 0;
        if (dir > 0) {
            // bids move up: new best bid, worst bid falls off; asks: best ask removed, new worst added
            out[n++] = new Change(Change.DELETE, 0, bidPx[depth - 1], 0);
            out[n++] = new Change(Change.DELETE, 1, askPx[0], 0);
        } else {
            out[n++] = new Change(Change.DELETE, 0, bidPx[0], 0);
            out[n++] = new Change(Change.DELETE, 1, askPx[depth - 1], 0);
        }
        midTicks += dir;
        long[] oldBid = bidPx.clone();
        long[] oldAsk = askPx.clone();
        long[] oldBidSz = bidSz.clone();
        long[] oldAskSz = askSz.clone();
        long bestBid = midTicks - spreadTicks / 2;
        long bestAsk = bestBid + spreadTicks;
        for (int i = 0; i < depth; i++) {
            bidPx[i] = bestBid - i;
            askPx[i] = bestAsk + i;
            bidSz[i] = sizeAt(oldBid, oldBidSz, bidPx[i], i);
            askSz[i] = sizeAt(oldAsk, oldAskSz, askPx[i], i);
        }
        if (dir > 0) {
            out[n++] = new Change(Change.NEW, 0, bidPx[0], bidSz[0]);
            out[n++] = new Change(Change.NEW, 1, askPx[depth - 1], askSz[depth - 1]);
        } else {
            out[n++] = new Change(Change.NEW, 0, bidPx[depth - 1], bidSz[depth - 1]);
            out[n++] = new Change(Change.NEW, 1, askPx[0], askSz[0]);
        }
        return Arrays.copyOf(out, n);
    }

    private long sizeAt(long[] oldPx, long[] oldSz, long px, int level) {
        for (int i = 0; i < oldPx.length; i++) {
            if (oldPx[i] == px) {
                return oldSz[i];
            }
        }
        return randomSize(level);
    }

    public int depth() {
        return depth;
    }

    public long bidPrice(int level) {
        return bidPx[level];
    }

    public long bidSize(int level) {
        return bidSz[level];
    }

    public long askPrice(int level) {
        return askPx[level];
    }

    public long askSize(int level) {
        return askSz[level];
    }

    public long midTicks() {
        return midTicks;
    }
}
