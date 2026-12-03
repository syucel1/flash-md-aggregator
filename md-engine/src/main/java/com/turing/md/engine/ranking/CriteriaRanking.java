package com.turing.md.engine.ranking;

import com.turing.md.common.LiquidityAttrs;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Ranking from an ordered list of criteria, configured as text (design doc 03 §5, OQ-4):
 *
 * <pre>
 *   ranking: firm, priority, fresh, size     # = DefaultRanking
 *   ranking: priority, fresh, size           # last look not penalised, display flag only
 * </pre>
 * The source id tie-break is always appended so output stays deterministic.
 */
public final class CriteriaRanking implements RankingPolicy {

    public enum Criterion {
        /** firm before last look */
        FIRM,
        /** higher configured source priority first */
        PRIORITY,
        /** later lastUpdate first */
        FRESH,
        /** larger size first */
        SIZE,
        /** sweepable before full amount */
        SWEEPABLE
    }

    private final Criterion[] criteria;

    public CriteriaRanking(Criterion... criteria) {
        this.criteria = criteria.clone();
    }

    public static CriteriaRanking parse(String spec) {
        List<String> parts = Arrays.stream(spec.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        Criterion[] c = new Criterion[parts.size()];
        for (int i = 0; i < c.length; i++) {
            String p = parts.get(i).toUpperCase(Locale.ROOT);
            switch (p) {
                case "FIRMNESS":
                    p = "FIRM";
                    break;
                case "FRESHNESS":
                case "AGE":
                    p = "FRESH";
                    break;
                case "QTY":
                    p = "SIZE";
                    break;
                default:
                    break;
            }
            try {
                c[i] = Criterion.valueOf(p);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("unknown ranking criterion '" + parts.get(i) + "', expected one of "
                        + Arrays.toString(Criterion.values()), e);
            }
        }
        return new CriteriaRanking(c);
    }

    public Criterion[] criteria() {
        return criteria.clone();
    }

    @Override
    public int compare(int sourceIdA, byte attrsA, int priorityA, long lastUpdateA, long qtyA,
                       int sourceIdB, byte attrsB, int priorityB, long lastUpdateB, long qtyB) {
        for (Criterion c : criteria) {
            int r;
            switch (c) {
                case FIRM:
                    r = Boolean.compare(LiquidityAttrs.isFirm(attrsB), LiquidityAttrs.isFirm(attrsA));
                    break;
                case PRIORITY:
                    r = Integer.compare(priorityB, priorityA);
                    break;
                case FRESH:
                    r = Long.compare(lastUpdateB, lastUpdateA);
                    break;
                case SIZE:
                    r = Long.compare(qtyB, qtyA);
                    break;
                case SWEEPABLE:
                    r = Boolean.compare(LiquidityAttrs.isSweepable(attrsB), LiquidityAttrs.isSweepable(attrsA));
                    break;
                default:
                    r = 0;
            }
            if (r != 0) {
                return r;
            }
        }
        return Integer.compare(sourceIdA, sourceIdB);
    }

    @Override
    public String toString() {
        return "CriteriaRanking" + Arrays.toString(criteria);
    }
}
