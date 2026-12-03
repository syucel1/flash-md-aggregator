package com.turing.md.engine;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.engine.book.BookView;
import com.turing.md.engine.ranking.RankingPolicy;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggSide;

import java.util.Arrays;

/**
 * Aggregated level book for one instrument (design doc 03 §3).
 *
 * <p>Builds the top {@code maxDepth} levels with a k-way merge over the source books on every
 * flush and diffs against what was published last time. Each source contributes the increment of
 * its <i>cumulative effective</i> size at every level (running sum for CLOBs, largest rung for full
 * amount ladders), so summing effective down the book gives what is really dealable; LP groups
 * (same bank on several venues) are then collapsed per {@link DuplicatePolicy}.
 *
 * <p>With a handful of sources and 20 levels the rebuild is a few hundred comparisons. Incremental
 * maintenance (doc 03 §3.2) stays on the list for when the latency numbers ask for it.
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
    /** Event time the book became crossed/locked, or 0. */
    long crossedSince;
    boolean crossAlerted;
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

    // per-build scratch, sized with the source array
    private long[] cum = new long[4];
    private long[] prevCum = new long[4];
    private long[] rawAt = new long[4];
    private long[] effAt = new long[4];
    private boolean[] atLevel = new boolean[4];
    private boolean[] dupAt = new boolean[4];
    private int[] group = new int[4];
    private long[] groupCum = new long[4];

    void rebuild(EngineConfig config) {
        ensureScratch();
        assignGroups(config);
        build(Side.BID, bidsCur, config);
        build(Side.ASK, asksCur, config);
    }

    private void ensureScratch() {
        if (cum.length < sources.length) {
            int n = sources.length;
            cum = new long[n];
            prevCum = new long[n];
            rawAt = new long[n];
            effAt = new long[n];
            atLevel = new boolean[n];
            dupAt = new boolean[n];
            group = new int[n];
            groupCum = new long[n];
        }
    }

    /**
     * Duplicate-LP groups (doc 03 §6): sources sharing a non-zero lpId whose policy isn't SUM.
     * group[s] = index of the group's first member, or -1 if the source counts on its own.
     */
    private void assignGroups(EngineConfig config) {
        for (int s = 0; s < sourceCount; s++) {
            group[s] = -1;
            int lp = sources[s].source().lpId();
            if (config.duplicatePolicy(lp) == DuplicatePolicy.SUM) {
                continue;
            }
            for (int o = 0; o < s; o++) {
                if (sources[o].source().lpId() == lp) {
                    group[s] = group[o] >= 0 ? group[o] : o;
                    group[o] = group[s];
                    break;
                }
            }
        }
    }

    private void build(Side side, AggLevels out, EngineConfig config) {
        out.clear();
        for (int s = 0; s < sourceCount; s++) {
            cursor[s] = 0;
            cum[s] = 0;
            groupCum[s] = 0;
        }
        while (out.levelCount < config.maxDepth()) {
            long best = Prices.NULL;
            for (int s = 0; s < sourceCount; s++) {
                SourceBook sb = sources[s];
                if (!sb.isDisplayable()) {
                    continue;
                }
                BookView v = sb.view();
                if (cursor[s] < v.levelCount(side)) {
                    long px = v.price(side, cursor[s]);
                    if (best == Prices.NULL || side.isBetter(px, best)) {
                        best = px;
                    }
                }
            }
            if (best == Prices.NULL) {
                break;
            }
            // pass 1: who quotes this price, and how far each source's cumulative effective moved
            for (int s = 0; s < sourceCount; s++) {
                prevCum[s] = cum[s];
                atLevel[s] = false;
                dupAt[s] = false;
                effAt[s] = 0;
                SourceBook sb = sources[s];
                if (!sb.isDisplayable()) {
                    continue;
                }
                BookView v = sb.view();
                if (cursor[s] < v.levelCount(side) && v.price(side, cursor[s]) == best) {
                    atLevel[s] = true;
                    rawAt[s] = v.rawQty(side, cursor[s]);
                    cum[s] = v.hasCumulativeEffective() ? v.cumulativeEffective(side, cursor[s]) : cum[s] + rawAt[s];
                    cursor[s]++;
                }
            }
            // pass 2: effective contribution per source
            for (int s = 0; s < sourceCount; s++) {
                if (atLevel[s] && group[s] < 0 && sources[s].isEffective()) {
                    effAt[s] = cum[s] - prevCum[s];
                }
            }
            for (int g = 0; g < sourceCount; g++) {
                if (group[g] == g) {
                    applyGroup(g, config);
                }
            }
            int level = out.beginLevel(best);
            for (int s = 0; s < sourceCount; s++) {
                if (!atLevel[s]) {
                    continue;
                }
                SourceBook sb = sources[s];
                byte attrs = LiquidityAttrs.withDuplicate(sb.attrs(), dupAt[s]);
                out.addContribution(sb.sourceId(), rawAt[s], effAt[s], attrs, sb.lastUpdateNs(), sb.source().priority());
                out.raw[level] += rawAt[s];
                out.effective[level] += effAt[s];
                if (LiquidityAttrs.isSweepable(attrs)) {
                    out.sweepable[level] += rawAt[s];
                }
                if (LiquidityAttrs.isFirm(attrs)) {
                    out.firm[level] += effAt[s];
                }
            }
            rank(out, level, config.ranking());
        }
    }

    /**
     * Effective contribution of one LP group at the current level. The group's cumulative
     * effective is MAX (or the preferred member's); the increment goes to the member that set it,
     * everyone else in the group quoting this price is marked duplicate.
     */
    private void applyGroup(int g, EngineConfig config) {
        int lp = sources[g].source().lpId();
        DuplicatePolicy policy = config.duplicatePolicy(lp);
        int preferred = -1;
        if (policy == DuplicatePolicy.PREFER) {
            int venue = config.preferredVenue(lp);
            for (int s = 0; s < sourceCount; s++) {
                if (group[s] == g && sources[s].isEffective() && sources[s].source().venueId() == venue) {
                    preferred = s;
                    break;
                }
            }
        }
        long groupNow;
        int winner = -1;
        if (preferred >= 0) {
            groupNow = cum[preferred];
            winner = atLevel[preferred] ? preferred : -1;
        } else {
            groupNow = 0;
            for (int s = 0; s < sourceCount; s++) {
                if (group[s] == g && sources[s].isEffective() && cum[s] > groupNow) {
                    groupNow = cum[s];
                }
            }
            for (int s = 0; s < sourceCount; s++) {
                // the member that moved the group max at this level; sources are in id order so ties are stable
                if (group[s] == g && atLevel[s] && sources[s].isEffective() && cum[s] == groupNow) {
                    winner = s;
                    break;
                }
            }
        }
        long inc = groupNow - groupCum[g];
        groupCum[g] = groupNow;
        for (int s = 0; s < sourceCount; s++) {
            if (group[s] != g || !atLevel[s]) {
                continue;
            }
            if (!sources[s].isEffective()) {
                effAt[s] = 0; // stale, not a duplicate
            } else if (s == winner && inc > 0) {
                effAt[s] = inc;
            } else {
                effAt[s] = 0;
                dupAt[s] = true;
            }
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

    boolean anyHalted() {
        for (int s = 0; s < sourceCount; s++) {
            if (sources[s].isHalted() && sources[s].isDisplayable()) {
                return true;
            }
        }
        return false;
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
