package com.turing.md.engine;

import java.util.Arrays;

/**
 * Engine-side working copy of one aggregated side: levels best first, contributions flat.
 * Two of these per side (current / previous) let the engine publish only what changed.
 */
final class AggLevels {

    int levelCount;
    long[] price = new long[32];
    long[] raw = new long[32];
    long[] effective = new long[32];
    long[] sweepable = new long[32];
    long[] firm = new long[32];
    int[] cStart = new int[32];
    int[] cCount = new int[32];

    int contribCount;
    int[] cSource = new int[128];
    long[] cQty = new long[128];
    long[] cEff = new long[128];
    byte[] cAttrs = new byte[128];
    long[] cLastUpdate = new long[128];
    int[] cPriority = new int[128];

    void clear() {
        levelCount = 0;
        contribCount = 0;
    }

    int beginLevel(long px) {
        if (levelCount == price.length) {
            int cap = price.length << 1;
            price = Arrays.copyOf(price, cap);
            raw = Arrays.copyOf(raw, cap);
            effective = Arrays.copyOf(effective, cap);
            sweepable = Arrays.copyOf(sweepable, cap);
            firm = Arrays.copyOf(firm, cap);
            cStart = Arrays.copyOf(cStart, cap);
            cCount = Arrays.copyOf(cCount, cap);
        }
        int i = levelCount++;
        price[i] = px;
        raw[i] = 0;
        effective[i] = 0;
        sweepable[i] = 0;
        firm[i] = 0;
        cStart[i] = contribCount;
        cCount[i] = 0;
        return i;
    }

    void addContribution(int sourceId, long qty, long eff, byte attrs, long lastUpdate, int priority) {
        if (contribCount == cSource.length) {
            int cap = cSource.length << 1;
            cSource = Arrays.copyOf(cSource, cap);
            cQty = Arrays.copyOf(cQty, cap);
            cEff = Arrays.copyOf(cEff, cap);
            cAttrs = Arrays.copyOf(cAttrs, cap);
            cLastUpdate = Arrays.copyOf(cLastUpdate, cap);
            cPriority = Arrays.copyOf(cPriority, cap);
        }
        int c = contribCount++;
        cSource[c] = sourceId;
        cQty[c] = qty;
        cEff[c] = eff;
        cAttrs[c] = attrs;
        cLastUpdate[c] = lastUpdate;
        cPriority[c] = priority;
        cCount[levelCount - 1]++;
    }

    void swapContributions(int a, int b) {
        int s = cSource[a];
        cSource[a] = cSource[b];
        cSource[b] = s;
        long q = cQty[a];
        cQty[a] = cQty[b];
        cQty[b] = q;
        long e = cEff[a];
        cEff[a] = cEff[b];
        cEff[b] = e;
        byte at = cAttrs[a];
        cAttrs[a] = cAttrs[b];
        cAttrs[b] = at;
        long lu = cLastUpdate[a];
        cLastUpdate[a] = cLastUpdate[b];
        cLastUpdate[b] = lu;
        int p = cPriority[a];
        cPriority[a] = cPriority[b];
        cPriority[b] = p;
    }

    /** Index of the level at {@code px}, or -1. Levels are few, linear scan is fine. */
    int indexOf(long px) {
        for (int i = 0; i < levelCount; i++) {
            if (price[i] == px) {
                return i;
            }
        }
        return -1;
    }

    /**
     * Same totals and same composition (source, qty, effective, attrs, in rank order) as
     * {@code other}'s level {@code j}. lastUpdate is deliberately ignored, otherwise every
     * update would republish every level of that source.
     */
    boolean sameLevel(int i, AggLevels other, int j) {
        if (price[i] != other.price[j] || raw[i] != other.raw[j] || effective[i] != other.effective[j]
                || sweepable[i] != other.sweepable[j] || firm[i] != other.firm[j] || cCount[i] != other.cCount[j]) {
            return false;
        }
        for (int k = 0; k < cCount[i]; k++) {
            int a = cStart[i] + k;
            int b = other.cStart[j] + k;
            if (cSource[a] != other.cSource[b] || cQty[a] != other.cQty[b] || cEff[a] != other.cEff[b] || cAttrs[a] != other.cAttrs[b]) {
                return false;
            }
        }
        return true;
    }

    void copyFrom(AggLevels o) {
        clear();
        for (int i = 0; i < o.levelCount; i++) {
            int l = beginLevel(o.price[i]);
            raw[l] = o.raw[i];
            effective[l] = o.effective[i];
            sweepable[l] = o.sweepable[i];
            firm[l] = o.firm[i];
            for (int k = 0; k < o.cCount[i]; k++) {
                int c = o.cStart[i] + k;
                addContribution(o.cSource[c], o.cQty[c], o.cEff[c], o.cAttrs[c], o.cLastUpdate[c], o.cPriority[c]);
            }
        }
    }
}
