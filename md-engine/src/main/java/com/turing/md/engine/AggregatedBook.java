package com.turing.md.engine;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.engine.book.PriceLevels;
import com.turing.md.engine.ranking.RankingPolicy;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggSide;

import java.util.Arrays;

/**
 * Aggregated level book for one instrument (design doc 03 §3).
 *
 * <p>Phase 0 builds the top {@code maxDepth} levels with a k-way merge over the source books on
 * every flush and diffs against what was published last time. With a handful of sources and 20
 * levels that's a few hundred comparisons, comfortably inside the latency budget; the incremental
 * maintenance described in doc 03 §3.2 comes with full amount ladders (TRNGMD-102), where the
 * cumulative effective sizes make a rebuild per update more expensive.
 */
final class AggregatedBook {

    private long instrument;
    private SourceBook[] sources = new SourceBook[4];
    private int sourceCount;
    private int[] cursor = new int[4];

    private AggLevels bidsCur = new AggLevels();
    private AggLevels bidsPrev = new AggLevels();
    private AggLevels asksCur = new AggLevels();
    private AggLevels asksPrev = new AggLevels();

    boolean dirty;
    boolean stateChanged;
    int triggerSourceId;
    long triggerTsRecv;
    long triggerTsNorm;

    AggregatedBook(long instrument) {
        this.instrument = instrument;
    }

    long instrument() {
        return instrument;
    }

    int sourceCount() {
        return sourceCount;
    }

    SourceBook source(int i) {
        return sources[i];
    }

    SourceBook find(int sourceId) {
        for (int i = 0; i < sourceCount; i++) {
            if (sources[i].sourceId() == sourceId) {
                return sources[i];
            }
        }
        return null;
    }

    void add(SourceBook sb) {
        if (sourceCount == sources.length) {
            sources = Arrays.copyOf(sources, sourceCount << 1);
            cursor = Arrays.copyOf(cursor, sourceCount << 1);
        }
        // keep sources ordered by id: makes the merge order (and so the output) independent of arrival order
        int at = sourceCount;
        while (at > 0 && sources[at - 1].sourceId() > sb.sourceId()) {
            sources[at] = sources[at - 1];
            at--;
        }
        sources[at] = sb;
        sourceCount++;
    }

    SourceBook remove(int sourceId) {
        for (int i = 0; i < sourceCount; i++) {
            if (sources[i].sourceId() == sourceId) {
                SourceBook sb = sources[i];
                System.arraycopy(sources, i + 1, sources, i, sourceCount - i - 1);
                sources[--sourceCount] = null;
                return sb;
            }
        }
        return null;
    }

    void markDirty(int sourceId, long tsRecv, long tsNorm) {
        dirty = true;
        triggerSourceId = sourceId;
        triggerTsRecv = tsRecv;
        triggerTsNorm = tsNorm;
    }

    // ------------------------------------------------------------------ build

    void rebuild(int maxDepth, RankingPolicy ranking) {
        build(Side.BID, bidsCur, maxDepth, ranking);
        build(Side.ASK, asksCur, maxDepth, ranking);
    }

    private void build(Side side, AggLevels out, int maxDepth, RankingPolicy ranking) {
        out.clear();
        for (int s = 0; s < sourceCount; s++) {
            cursor[s] = 0;
        }
        while (out.levelCount < maxDepth) {
            long best = Prices.NULL;
            for (int s = 0; s < sourceCount; s++) {
                SourceBook sb = sources[s];
                if (!sb.isDisplayable()) {
                    continue;
                }
                PriceLevels lv = sb.book().side(side);
                if (cursor[s] < lv.count()) {
                    long px = lv.price(cursor[s]);
                    if (best == Prices.NULL || side.isBetter(px, best)) {
                        best = px;
                    }
                }
            }
            if (best == Prices.NULL) {
                break;
            }
            int level = out.beginLevel(best);
            for (int s = 0; s < sourceCount; s++) {
                SourceBook sb = sources[s];
                if (!sb.isDisplayable()) {
                    continue;
                }
                PriceLevels lv = sb.book().side(side);
                if (cursor[s] < lv.count() && lv.price(cursor[s]) == best) {
                    long qty = lv.qty(cursor[s]);
                    byte attrs = sb.attrs();
                    // phase 0: sweepable only, so effective == displayed size for sources that are UP
                    long eff = sb.isEffective() ? qty : 0;
                    out.addContribution(sb.sourceId(), qty, eff, attrs, sb.lastUpdateNs(), sb.source().priority());
                    out.raw[level] += qty;
                    out.effective[level] += eff;
                    if (LiquidityAttrs.isSweepable(attrs)) {
                        out.sweepable[level] += qty;
                    }
                    if (LiquidityAttrs.isFirm(attrs)) {
                        out.firm[level] += eff;
                    }
                    cursor[s]++;
                }
            }
            rank(out, level, ranking);
        }
    }

    /** Insertion sort of one level's contributions; levels have a handful of contributions. */
    private static void rank(AggLevels l, int level, RankingPolicy ranking) {
        int from = l.cStart[level];
        int to = from + l.cCount[level];
        for (int i = from + 1; i < to; i++) {
            int j = i;
            while (j > from && ranking.compare(
                    l.cSource[j], l.cAttrs[j], l.cPriority[j], l.cLastUpdate[j], l.cQty[j],
                    l.cSource[j - 1], l.cAttrs[j - 1], l.cPriority[j - 1], l.cLastUpdate[j - 1], l.cQty[j - 1]) < 0) {
                l.swapContributions(j, j - 1);
                j--;
            }
        }
    }

    // ------------------------------------------------------------------ publish

    long bestBid() {
        return bidsCur.levelCount > 0 ? bidsCur.price[0] : Prices.NULL;
    }

    long bestAsk() {
        return asksCur.levelCount > 0 ? asksCur.price[0] : Prices.NULL;
    }

    int crossFlags() {
        long b = bestBid();
        long a = bestAsk();
        if (b == Prices.NULL || a == Prices.NULL) {
            return 0;
        }
        if (b > a) {
            return AggBook.FLAG_CROSSED;
        }
        return b == a ? AggBook.FLAG_LOCKED : 0;
    }

    /** Writes the changed + removed levels into {@code msg}. Returns how many levels were written. */
    int writeChanges(AggBook msg) {
        return writeChanges(bidsCur, bidsPrev, msg.bids()) + writeChanges(asksCur, asksPrev, msg.asks());
    }

    private static int writeChanges(AggLevels cur, AggLevels prev, AggSide out) {
        int n = 0;
        for (int i = 0; i < cur.levelCount; i++) {
            int j = prev.indexOf(cur.price[i]);
            if (j >= 0 && cur.sameLevel(i, prev, j)) {
                continue;
            }
            writeLevel(cur, i, out);
            n++;
        }
        for (int j = 0; j < prev.levelCount; j++) {
            if (cur.indexOf(prev.price[j]) < 0) {
                out.beginLevel(prev.price[j], 0, 0, 0, 0);
                n++;
            }
        }
        return n;
    }

    void writeFull(AggBook msg) {
        for (int i = 0; i < bidsCur.levelCount; i++) {
            writeLevel(bidsCur, i, msg.bids());
        }
        for (int i = 0; i < asksCur.levelCount; i++) {
            writeLevel(asksCur, i, msg.asks());
        }
    }

    private static void writeLevel(AggLevels l, int i, AggSide out) {
        out.beginLevel(l.price[i], l.raw[i], l.effective[i], l.sweepable[i], l.firm[i]);
        for (int k = 0; k < l.cCount[i]; k++) {
            int c = l.cStart[i] + k;
            out.addContribution(l.cSource[c], l.cQty[c], l.cEff[c], l.cAttrs[c], l.cLastUpdate[c], k);
        }
    }

    /** Current becomes "what was published". */
    void commit() {
        AggLevels t = bidsPrev;
        bidsPrev = bidsCur;
        bidsCur = t;
        t = asksPrev;
        asksPrev = asksCur;
        asksCur = t;
        // keep cur == prev so a rebuild that changes nothing diffs to nothing
        bidsCur.copyFrom(bidsPrev);
        asksCur.copyFrom(asksPrev);
        dirty = false;
        stateChanged = false;
    }

    boolean isEmpty() {
        return sourceCount == 0;
    }

    int bidLevels() {
        return bidsCur.levelCount;
    }

    int askLevels() {
        return asksCur.levelCount;
    }

    @Override
    public String toString() {
        return "AggregatedBook[" + InstrumentKey.toString(instrument) + ", sources=" + sourceCount + "]";
    }
}
