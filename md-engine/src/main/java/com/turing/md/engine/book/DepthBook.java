package com.turing.md.engine.book;

import com.turing.md.common.BookAction;
import com.turing.md.common.Side;
import com.turing.md.common.collections.Long2LongHashMap;

import java.util.Arrays;

/**
 * Book of one source for one instrument, for sweepable (CLOB) feeds. Handles market-by-price
 * (entryId == price, one entry per level) and market-by-order (many entries per level) the same
 * way: entries are kept in a slot table, levels aggregate them (design doc 03 §2).
 *
 * <p>Venues are sloppy about NEW vs CHANGE, so: NEW on an existing entry acts as CHANGE, CHANGE on
 * a missing entry acts as NEW, DELETE of a missing entry is counted and ignored.
 */
public final class DepthBook implements BookView {

    private static final long NO_SLOT = -1;

    private final PriceLevels bids = new PriceLevels(Side.BID);
    private final PriceLevels asks = new PriceLevels(Side.ASK);

    private final Long2LongHashMap slotByEntry = new Long2LongHashMap(64, NO_SLOT);
    private long[] entryKey = new long[64];
    private long[] entryPrice = new long[64];
    private long[] entryQty = new long[64];
    private byte[] entrySide = new byte[64];
    private int[] freeSlots = new int[64];
    private int freeCount;
    private int nextSlot;

    private long unknownDeletes;

    /** Entry ids must be unique per book; both sides share the id space, so key = id * 2 + side. */
    private static long key(Side side, long entryId) {
        return (entryId << 1) | side.code();
    }

    public void clear() {
        bids.clear();
        asks.clear();
        slotByEntry.clear();
        freeCount = 0;
        nextSlot = 0;
    }

    public void addEntry(Side side, long entryId, long price, long qty) {
        apply(BookAction.NEW, side, entryId, price, qty);
    }

    /** Applies one change. Returns false if it was a no-op (e.g. delete of an unknown entry). */
    public boolean apply(BookAction action, Side side, long entryId, long price, long qty) {
        long k = key(side, entryId);
        long slot = slotByEntry.get(k);
        PriceLevels levels = side == Side.BID ? bids : asks;
        if (action == BookAction.DELETE || qty <= 0) {
            if (slot == NO_SLOT) {
                unknownDeletes++;
                return false;
            }
            int s = (int) slot;
            levels.remove(entryPrice[s], entryQty[s]);
            slotByEntry.remove(k);
            release(s);
            return true;
        }
        if (slot == NO_SLOT) {
            int s = allocate();
            entryKey[s] = k;
            entryPrice[s] = price;
            entryQty[s] = qty;
            entrySide[s] = (byte) side.code();
            slotByEntry.put(k, s);
            levels.add(price, qty);
            return true;
        }
        int s = (int) slot;
        if (entryPrice[s] == price) {
            levels.adjust(price, qty - entryQty[s]);
        } else {
            // price amend on an order: move it
            levels.remove(entryPrice[s], entryQty[s]);
            levels.add(price, qty);
            entryPrice[s] = price;
        }
        entryQty[s] = qty;
        return true;
    }

    private int allocate() {
        if (freeCount > 0) {
            return freeSlots[--freeCount];
        }
        if (nextSlot == entryKey.length) {
            int cap = entryKey.length << 1;
            entryKey = Arrays.copyOf(entryKey, cap);
            entryPrice = Arrays.copyOf(entryPrice, cap);
            entryQty = Arrays.copyOf(entryQty, cap);
            entrySide = Arrays.copyOf(entrySide, cap);
        }
        return nextSlot++;
    }

    private void release(int slot) {
        if (freeCount == freeSlots.length) {
            freeSlots = Arrays.copyOf(freeSlots, freeSlots.length << 1);
        }
        freeSlots[freeCount++] = slot;
    }

    public PriceLevels side(Side side) {
        return side == Side.BID ? bids : asks;
    }

    public PriceLevels bids() {
        return bids;
    }

    public PriceLevels asks() {
        return asks;
    }

    public int entryCount() {
        return slotByEntry.size();
    }

    public long unknownDeletes() {
        return unknownDeletes;
    }

    @Override
    public boolean isEmpty() {
        return bids.count() == 0 && asks.count() == 0;
    }

    @Override
    public int levelCount(Side side) {
        return side(side).count();
    }

    @Override
    public long price(Side side, int level) {
        return side(side).price(level);
    }

    @Override
    public long rawQty(Side side, int level) {
        return side(side).qty(level);
    }

    /** CLOB liquidity is additive: effective is a running sum of rawQty, no cumulative table needed. */
    @Override
    public boolean hasCumulativeEffective() {
        return false;
    }

    @Override
    public long cumulativeEffective(Side side, int level) {
        throw new UnsupportedOperationException("depth books are additive");
    }
}
