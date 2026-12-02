package com.turing.md.common.calendar;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Dates;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A tenor set resolved for one pair on one trade date: the value date of every tenor, in date
 * order, plus spot. This is what turns "1M" into a book key and, the other way round, what lets a
 * forwards grid label an outright book with its tenor.
 *
 * <p>Two tenors can land on the same date (SN and 1D, or 4W and 1M around a holiday). The
 * shorter label wins for display, the other is kept as an alias so lookups by either still work.
 *
 * <p>Immutable; rebuild at the trade date roll. Building does a handful of calendar walks, so
 * callers cache it per (pair, trade date) - see {@link #resolve}.
 */
public final class TenorLadder {

    /** One rung: tenor label and its value date. */
    public record Point(Tenor tenor, int valueDate, List<Tenor> aliases) {
        public String label() {
            return tenor.code();
        }
    }

    private final int ccyPair;
    private final int tradeDate;
    private final int spotDate;
    private final List<Point> points;

    private TenorLadder(int ccyPair, int tradeDate, int spotDate, List<Point> points) {
        this.ccyPair = ccyPair;
        this.tradeDate = tradeDate;
        this.spotDate = spotDate;
        this.points = Collections.unmodifiableList(points);
    }

    public static TenorLadder resolve(int ccyPair, int tradeDate, TenorSet set, ValueDateCalculator dates) {
        int spot = dates.spotDate(ccyPair, tradeDate);
        List<Tenor> all = new ArrayList<>(set.tenors());
        all.add(Tenor.SPOT);
        all.sort((a, b) -> Integer.compare(TenorSet.approxDays(a), TenorSet.approxDays(b)));
        List<Point> pts = new ArrayList<>();
        for (Tenor t : all) {
            int vd;
            try {
                vd = dates.valueDate(ccyPair, tradeDate, t);
            } catch (IllegalArgumentException e) {
                continue; // e.g. ON / TN for a pair that settles T+1: no such date
            }
            if (t.isPreSpot() && vd >= spot) {
                continue; // pre-spot tenor that isn't before spot (T+1 pairs late in the day): meaningless
            }
            Point same = null;
            for (Point p : pts) {
                if (p.valueDate() == vd) {
                    same = p;
                    break;
                }
            }
            if (same == null) {
                pts.add(new Point(t, vd, new ArrayList<>()));
            } else {
                same.aliases().add(t);
            }
        }
        pts.sort((a, b) -> Integer.compare(a.valueDate(), b.valueDate()));
        List<Point> frozen = new ArrayList<>(pts.size());
        for (Point p : pts) {
            frozen.add(new Point(p.tenor(), p.valueDate(), List.copyOf(p.aliases())));
        }
        return new TenorLadder(ccyPair, tradeDate, spot, frozen);
    }

    public int ccyPair() {
        return ccyPair;
    }

    public int tradeDate() {
        return tradeDate;
    }

    public int spotDate() {
        return spotDate;
    }

    /** All points including spot, by value date. */
    public List<Point> points() {
        return points;
    }

    /** Value date of a tenor (or one of its aliases), {@link Dates#NONE} if not in the ladder. */
    public int valueDateOf(Tenor t) {
        if (t.unit() == Tenor.Unit.SPOT) {
            return spotDate;
        }
        for (Point p : points) {
            if (p.tenor().equals(t) || p.aliases().contains(t)) {
                return p.valueDate();
            }
        }
        return Dates.NONE;
    }

    /** Tenor label for a value date, or null for a broken date. */
    public Tenor tenorOf(int valueDate) {
        for (Point p : points) {
            if (p.valueDate() == valueDate) {
                return p.tenor();
            }
        }
        return null;
    }

    /**
     * Display label: the tenor if the date is on the ladder, else the date itself ("2027-01-15"),
     * which is what traders call a broken date anyway.
     */
    public String labelOf(int valueDate) {
        Tenor t = tenorOf(valueDate);
        return t != null ? t.code() : Dates.toIsoString(valueDate);
    }

    /** Index of the point at or before the date, -1 if the date is before the first point. */
    public int floorIndex(int valueDate) {
        int idx = -1;
        for (int i = 0; i < points.size(); i++) {
            if (points.get(i).valueDate() <= valueDate) {
                idx = i;
            } else {
                break;
            }
        }
        return idx;
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder(CcyPair.toString(ccyPair)).append(" @").append(Dates.toIsoString(tradeDate)).append(" [");
        for (int i = 0; i < points.size(); i++) {
            Point p = points.get(i);
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(p.label()).append('=').append(Dates.toIsoString(p.valueDate()));
        }
        return sb.append(']').toString();
    }
}
