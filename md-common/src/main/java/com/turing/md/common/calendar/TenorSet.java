package com.turing.md.common.calendar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The forward tenors we subscribe to and show, in display order (shortest first). Parsed from
 * config like {@code "SN, 1W, 2W, 1M, 2M, 3M, 6M, 1Y"}. Spot is never part of a tenor set: it's
 * always there. Broken dates can't be in a set either: they have no tenor to subscribe with.
 */
public final class TenorSet {

    // must come before DEFAULT: static initialisers run top to bottom
    private static final Comparator<Tenor> BY_LENGTH = Comparator.comparingInt(TenorSet::approxDays);

    /** OQ-7 proposal, until the desk says otherwise. */
    public static final TenorSet DEFAULT = parse("SN,1W,2W,1M,2M,3M,6M,1Y");

    private final List<Tenor> tenors;

    private TenorSet(List<Tenor> tenors) {
        this.tenors = Collections.unmodifiableList(tenors);
    }

    public static TenorSet of(List<Tenor> tenors) {
        Set<Tenor> uniq = new LinkedHashSet<>();
        for (Tenor t : tenors) {
            if (t.unit() == Tenor.Unit.SPOT) {
                continue;
            }
            if (t.unit() == Tenor.Unit.BROKEN) {
                throw new IllegalArgumentException("a tenor set can't contain BROKEN");
            }
            uniq.add(t);
        }
        List<Tenor> sorted = new ArrayList<>(uniq);
        sorted.sort(BY_LENGTH);
        return new TenorSet(sorted);
    }

    /** "SN, 1W, M1, 1M" - any form {@link TenorCodes} reads; duplicates and spot are dropped. */
    public static TenorSet parse(String spec) {
        List<Tenor> out = new ArrayList<>();
        if (spec != null) {
            for (String p : spec.split("[,\\s]+")) {
                if (!p.isEmpty()) {
                    out.add(TenorCodes.parse(p));
                }
            }
        }
        return of(out);
    }

    public List<Tenor> tenors() {
        return tenors;
    }

    public int size() {
        return tenors.size();
    }

    public boolean isEmpty() {
        return tenors.isEmpty();
    }

    public boolean contains(Tenor t) {
        return tenors.contains(t);
    }

    /** Rough length in days, only for ordering (ON &lt; TN &lt; SN &lt; 1W ... &lt; 1Y). */
    static int approxDays(Tenor t) {
        switch (t.unit()) {
            case ON:
                return -2;
            case TN:
                return -1;
            case SPOT:
                return 0;
            case SN:
                return 1;
            case DAY:
                return t.amount();
            case WEEK:
                return 7 * t.amount();
            case MONTH:
                return 30 * t.amount() + 1; // 1M after 4W
            case YEAR:
                return 365 * t.amount() + 2; // 1Y after 12M
            default:
                return Integer.MAX_VALUE;
        }
    }

    public String toSpec() {
        StringBuilder sb = new StringBuilder();
        for (Tenor t : tenors) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(t.code());
        }
        return sb.toString();
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof TenorSet s && s.tenors.equals(tenors);
    }

    @Override
    public int hashCode() {
        return tenors.hashCode();
    }

    @Override
    public String toString() {
        return "TenorSet[" + toSpec() + "]";
    }
}
