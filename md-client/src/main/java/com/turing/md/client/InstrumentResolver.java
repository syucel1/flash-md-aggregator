package com.turing.md.client;

import com.turing.md.common.Dates;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.ProductType;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorLadder;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.calendar.TradeDateTracker;
import com.turing.md.common.calendar.ValueDateCalculator;
import com.turing.md.common.collections.Long2LongHashMap;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Selectors -&gt; "is this book wanted, and how do I label it". The trade date comes from the
 * messages' own time (tsAgg), not the wall clock, so a replay of last Tuesday resolves "1M" the
 * way it resolved on Tuesday.
 *
 * <p>Per (pair, trade date) the tenor ladder is built once; decisions per instrument are cached
 * and dropped at the roll.
 */
final class InstrumentResolver {

    private static final long UNKNOWN = Long.MIN_VALUE;

    private final List<InstrumentSelector> selectors;
    private final ValueDateCalculator dates;
    private final TradeDateTracker tradeDate;
    private final TenorSet labelTenors;
    private final Map<Integer, TenorLadder> ladders = new HashMap<>();
    /** instrument -&gt; 1 wanted / 0 not */
    private final Long2LongHashMap decisions = new Long2LongHashMap(64, UNKNOWN);
    private long rolls;

    InstrumentResolver(List<InstrumentSelector> selectors, ValueDateCalculator dates, TradeDateClock clock, TenorSet labelTenors) {
        this.selectors = List.copyOf(selectors);
        this.dates = dates;
        this.tradeDate = new TradeDateTracker(clock);
        this.labelTenors = labelTenors;
    }

    /** Moves the trade date with message time; true if it rolled (callers re-check their books). */
    boolean onTime(long epochNanos) {
        if (tradeDate.onTime(epochNanos) != 0) {
            ladders.clear();
            decisions.clear();
            rolls++;
            return true;
        }
        return false;
    }

    int tradeDate() {
        return tradeDate.tradeDate();
    }

    boolean wants(long instrument) {
        long d = decisions.get(instrument);
        if (d != UNKNOWN) {
            return d == 1;
        }
        boolean w = false;
        for (InstrumentSelector s : selectors) {
            int outrightDate = 0;
            if (s instanceof InstrumentSelector.Outright o) {
                outrightDate = ladder(o.ccyPair()).valueDateOf(o.tenor());
                if (outrightDate == Dates.NONE) {
                    outrightDate = dates.valueDate(o.ccyPair(), tradeDate(), o.tenor());
                }
            }
            if (s.matches(instrument, outrightDate)) {
                w = true;
                break;
            }
        }
        decisions.put(instrument, w ? 1 : 0);
        return w;
    }

    /** "SP", "1M", or the ISO date for a broken date. */
    String label(long instrument) {
        if (InstrumentKey.product(instrument) == ProductType.SPOT) {
            return "SP";
        }
        int pair = InstrumentKey.ccyPair(instrument);
        int vd = InstrumentKey.valueDate(instrument);
        TenorLadder l = ladder(pair);
        Tenor t = l.tenorOf(vd);
        if (t != null) {
            return t.code();
        }
        for (InstrumentSelector s : selectors) {
            if (s instanceof InstrumentSelector.Outright o && o.ccyPair() == pair
                    && dates.valueDate(pair, tradeDate(), o.tenor()) == vd) {
                return o.tenor().code();
            }
        }
        return Dates.toIsoString(vd);
    }

    int spotDate(int pair) {
        return ladder(pair).spotDate();
    }

    private TenorLadder ladder(int pair) {
        return ladders.computeIfAbsent(pair, p -> TenorLadder.resolve(p, tradeDate(), labelTenors, dates));
    }

    long rolls() {
        return rolls;
    }
}
