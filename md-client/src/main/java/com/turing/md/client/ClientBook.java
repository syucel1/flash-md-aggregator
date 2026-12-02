package com.turing.md.client;

import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggSide;
import com.turing.md.schema.aggregated.FilterProfile;

import java.util.Arrays;

/**
 * One aggregated book, kept in primitive arrays (the mirror the GUI gateway uses allocates a
 * level object per change; an algo reading thousands of updates a second shouldn't). Levels are
 * kept best first; an update's levels are upserted / removed by binary search.
 *
 * <p>Single threaded: owned by whoever polls the client.
 */
final class ClientBook implements AggBookView {

    /** Per side storage. Contributions are a fixed block per level slot. */
    static final class Levels {
        private final boolean bid;
        int count;
        long[] price = new long[32];
        long[] raw = new long[32];
        long[] eff = new long[32];
        long[] firm = new long[32];
        int[] cCount = new int[32];
        int maxContrib = 8;
        int[] cSource = new int[32 * 8];
        long[] cQty = new long[32 * 8];
        long[] cEff = new long[32 * 8];
        byte[] cAttrs = new byte[32 * 8];

        Levels(boolean bid) {
            this.bid = bid;
        }

        void clear() {
            count = 0;
        }

        /** Index of the price, or -(insertion point) - 1, in best-first order. */
        int find(long px) {
            int lo = 0;
            int hi = count - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                long p = price[mid];
                if (p == px) {
                    return mid;
                }
                boolean before = bid ? p > px : p < px;
                if (before) {
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return -(lo + 1);
        }

        void apply(AggSide s, int lvl) {
            long px = s.price(lvl);
            int i = find(px);
            if (s.rawQty(lvl) == 0 && s.contribCount(lvl) == 0) {
                if (i >= 0) {
                    remove(i);
                }
                return;
            }
            if (i < 0) {
                i = -i - 1;
                insertAt(i);
            }
            price[i] = px;
            raw[i] = s.rawQty(lvl);
            eff[i] = s.effectiveQty(lvl);
            firm[i] = s.firmQty(lvl);
            int n = s.contribCount(lvl);
            if (n > maxContrib) {
                growContrib(n);
            }
            cCount[i] = n;
            int base = i * maxContrib;
            for (int k = 0; k < n; k++) {
                int c = s.contribStart(lvl) + k;
                cSource[base + k] = s.cSourceId(c);
                cQty[base + k] = s.cQty(c);
                cEff[base + k] = s.cEffQty(c);
                cAttrs[base + k] = s.cAttrs(c);
            }
        }

        private void insertAt(int i) {
            if (count == price.length) {
                int cap = count * 2;
                price = Arrays.copyOf(price, cap);
                raw = Arrays.copyOf(raw, cap);
                eff = Arrays.copyOf(eff, cap);
                firm = Arrays.copyOf(firm, cap);
                cCount = Arrays.copyOf(cCount, cap);
                cSource = Arrays.copyOf(cSource, cap * maxContrib);
                cQty = Arrays.copyOf(cQty, cap * maxContrib);
                cEff = Arrays.copyOf(cEff, cap * maxContrib);
                cAttrs = Arrays.copyOf(cAttrs, cap * maxContrib);
            }
            int tail = count - i;
            System.arraycopy(price, i, price, i + 1, tail);
            System.arraycopy(raw, i, raw, i + 1, tail);
            System.arraycopy(eff, i, eff, i + 1, tail);
            System.arraycopy(firm, i, firm, i + 1, tail);
            System.arraycopy(cCount, i, cCount, i + 1, tail);
            System.arraycopy(cSource, i * maxContrib, cSource, (i + 1) * maxContrib, tail * maxContrib);
            System.arraycopy(cQty, i * maxContrib, cQty, (i + 1) * maxContrib, tail * maxContrib);
            System.arraycopy(cEff, i * maxContrib, cEff, (i + 1) * maxContrib, tail * maxContrib);
            System.arraycopy(cAttrs, i * maxContrib, cAttrs, (i + 1) * maxContrib, tail * maxContrib);
            count++;
        }

        private void remove(int i) {
            int tail = count - i - 1;
            System.arraycopy(price, i + 1, price, i, tail);
            System.arraycopy(raw, i + 1, raw, i, tail);
            System.arraycopy(eff, i + 1, eff, i, tail);
            System.arraycopy(firm, i + 1, firm, i, tail);
            System.arraycopy(cCount, i + 1, cCount, i, tail);
            System.arraycopy(cSource, (i + 1) * maxContrib, cSource, i * maxContrib, tail * maxContrib);
            System.arraycopy(cQty, (i + 1) * maxContrib, cQty, i * maxContrib, tail * maxContrib);
            System.arraycopy(cEff, (i + 1) * maxContrib, cEff, i * maxContrib, tail * maxContrib);
            System.arraycopy(cAttrs, (i + 1) * maxContrib, cAttrs, i * maxContrib, tail * maxContrib);
            count--;
        }

        /** Re-lays every slot with a bigger contribution block (rare: more sources at one price than ever before). */
        private void growContrib(int need) {
            int nm = Math.max(need, maxContrib * 2);
            int cap = price.length;
            int[] s2 = new int[cap * nm];
            long[] q2 = new long[cap * nm];
            long[] e2 = new long[cap * nm];
            byte[] a2 = new byte[cap * nm];
            for (int i = 0; i < count; i++) {
                System.arraycopy(cSource, i * maxContrib, s2, i * nm, cCount[i]);
                System.arraycopy(cQty, i * maxContrib, q2, i * nm, cCount[i]);
                System.arraycopy(cEff, i * maxContrib, e2, i * nm, cCount[i]);
                System.arraycopy(cAttrs, i * maxContrib, a2, i * nm, cCount[i]);
            }
            cSource = s2;
            cQty = q2;
            cEff = e2;
            cAttrs = a2;
            maxContrib = nm;
        }
    }

    private final long instrument;
    private final int shardId;
    private final FilterProfile profile;
    private final Levels bids = new Levels(true);
    private final Levels asks = new Levels(false);
    boolean synced;
    private int flags;
    private long tsAgg;
    private long version;

    ClientBook(long instrument, int shardId, FilterProfile profile) {
        this.instrument = instrument;
        this.shardId = shardId;
        this.profile = profile;
    }

    void apply(AggBook msg, boolean snapshot) {
        if (snapshot) {
            bids.clear();
            asks.clear();
        }
        AggSide b = msg.bids();
        for (int i = 0; i < b.levelCount(); i++) {
            bids.apply(b, i);
        }
        AggSide a = msg.asks();
        for (int i = 0; i < a.levelCount(); i++) {
            asks.apply(a, i);
        }
        flags = msg.flags();
        tsAgg = msg.tsAgg();
        version++;
    }

    int shardId() {
        return shardId;
    }

    private Levels s(Side side) {
        return side == Side.BID ? bids : asks;
    }

    @Override
    public long instrument() {
        return instrument;
    }

    @Override
    public FilterProfile profile() {
        return profile;
    }

    @Override
    public int levelCount(Side side) {
        return s(side).count;
    }

    @Override
    public long price(Side side, int level) {
        return s(side).price[level];
    }

    @Override
    public long qty(Side side, int level) {
        Levels l = s(side);
        switch (profile) {
            case DISPLAY:
                return l.raw[level];
            case EFFECTIVE:
                return l.eff[level];
            case FIRM_ONLY:
                return l.firm[level];
            default:
                throw new IllegalStateException();
        }
    }

    @Override
    public long rawQty(Side side, int level) {
        return s(side).raw[level];
    }

    @Override
    public int contributionCount(Side side, int level) {
        return s(side).cCount[level];
    }

    @Override
    public int contributionSource(Side side, int level, int k) {
        Levels l = s(side);
        return l.cSource[level * l.maxContrib + k];
    }

    @Override
    public long contributionQty(Side side, int level, int k) {
        Levels l = s(side);
        return profile == FilterProfile.DISPLAY ? l.cQty[level * l.maxContrib + k] : l.cEff[level * l.maxContrib + k];
    }

    @Override
    public byte contributionAttrs(Side side, int level, int k) {
        Levels l = s(side);
        return l.cAttrs[level * l.maxContrib + k];
    }

    @Override
    public long best(Side side) {
        int n = levelCount(side);
        for (int i = 0; i < n; i++) {
            if (qty(side, i) > 0) {
                return price(side, i);
            }
        }
        return Prices.NULL;
    }

    @Override
    public long cumulativeQty(Side side, int level) {
        long c = 0;
        for (int i = 0; i <= level; i++) {
            c += qty(side, i);
        }
        return c;
    }

    @Override
    public boolean isSynced() {
        return synced;
    }

    @Override
    public boolean isCrossed() {
        return (flags & AggBook.FLAG_CROSSED) != 0;
    }

    @Override
    public boolean isHalted() {
        return (flags & AggBook.FLAG_HALTED) != 0;
    }

    @Override
    public long tsAgg() {
        return tsAgg;
    }

    @Override
    public long version() {
        return version;
    }

    @Override
    public String toString() {
        return "ClientBook[" + Long.toHexString(instrument) + " bids=" + bids.count + " asks=" + asks.count + " v" + version
                + (synced ? "" : " UNSYNCED") + "]";
    }
}
