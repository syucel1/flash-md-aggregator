package com.turing.md.gateway.market;

import com.turing.md.common.Dates;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.ProductType;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TenorLadder;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.calendar.TradeDateTracker;
import com.turing.md.common.calendar.ValueDateCalculator;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;

/**
 * Which books exist per pair, in the terms the UI asks in: "EURUSD spot", "EURUSD 1M". Books are
 * keyed by value date (design doc 01 §3); the index resolves tenors to today's dates with the
 * same calendars as the normaliser, and labels outright books with their tenor for the grid.
 *
 * <p>The trade date follows message time (tsAgg) so a gateway replaying yesterday labels like
 * yesterday. At the roll, outright books with a date before the new trade date are forgotten.
 * Single threaded (gateway thread).
 */
public final class InstrumentIndex {

    private final ValueDateCalculator dates;
    private final TenorSet tenors;
    private final TradeDateTracker tradeDate = new TradeDateTracker(new TradeDateClock());
    private final Map<Integer, Long> spot = new HashMap<>();
    private final Map<Integer, NavigableMap<Integer, Long>> outrights = new HashMap<>();
    private final Map<Integer, TenorLadder> ladders = new HashMap<>();
    private boolean initilised;

    public InstrumentIndex(HolidayCalendars calendars, TenorSet tenors) {
        this.dates = new ValueDateCalculator(calendars);
        this.tenors = tenors;
    }

    /** Records a book's existence. Returns true if this message rolled the trade date. */
    public boolean onBook(long key, long tsAgg) {
        boolean rolled = false;
        if (tsAgg > 0) {
            rolled = tradeDate.onTime(tsAgg) != 0;
            initilised = true;
        }
        if (rolled) {
            ladders.clear();
            int td = tradeDate();
            for (NavigableMap<Integer, Long> m : outrights.values()) {
                m.headMap(td, false).clear();
            }
        }
        int pair = InstrumentKey.ccyPair(key);
        if (InstrumentKey.product(key) == ProductType.SPOT) {
            Long cur = spot.get(pair);
            if (cur == null || InstrumentKey.valueDate(key) >= InstrumentKey.valueDate(cur)) {
                spot.put(pair, key);
            }
        } else if (InstrumentKey.product(key) == ProductType.OUTRIGHT) {
            outrights.computeIfAbsent(pair, p -> new TreeMap<>()).put(InstrumentKey.valueDate(key), key);
        }
        return rolled;
    }

    /** Trade date of the last message seen, or of the wall clock if none came yet. */
    public int tradeDate() {
        if (!initilised) {
            tradeDate.onTime(System.currentTimeMillis() * 1_000_000L);
            initilised = true;
        }
        return tradeDate.tradeDate();
    }

    public Set<Integer> pairs() {
        return Collections.unmodifiableSet(spot.keySet());
    }

    public boolean hasPair(int pair) {
        return spot.containsKey(pair) || outrights.containsKey(pair);
    }

    /** Spot book of a pair (latest value date seen), {@link InstrumentKey#NONE} if none. */
    public long spot(int pair) {
        Long k = spot.get(pair);
        return k == null ? InstrumentKey.NONE : k;
    }

    /**
     * Book for a tenor ("SP", "1M", "M1"...): spot, or the outright on the tenor's value date
     * today. {@link InstrumentKey#NONE} if no such book exists (yet).
     *
     * @throws IllegalArgumentException if the tenor isn't one
     */
    public long resolve(int pair, String tenor) {
        Tenor t = TenorCodes.parse(tenor);
        if (t.unit() == Tenor.Unit.SPOT) {
            return spot(pair);
        }
        int vd = valueDate(pair, t);
        NavigableMap<Integer, Long> m = outrights.get(pair);
        Long k = m == null ? null : m.get(vd);
        return k == null ? InstrumentKey.NONE : k;
    }

    /** Value date of a tenor for the pair today. */
    public int valueDate(int pair, Tenor t) {
        int vd = ladder(pair).valueDateOf(t);
        return vd != Dates.NONE ? vd : dates.valueDate(pair, tradeDate(), t);
    }

    /** "SP", the tenor of the date, or the ISO date for a broken date. */
    public String label(long key) {
        if (InstrumentKey.product(key) == ProductType.SPOT) {
            return "SP";
        }
        return ladder(InstrumentKey.ccyPair(key)).labelOf(InstrumentKey.valueDate(key));
    }

    /** Outright books of a pair by value date. */
    public NavigableMap<Integer, Long> outrights(int pair) {
        NavigableMap<Integer, Long> m = outrights.get(pair);
        return m == null ? Collections.emptyNavigableMap() : Collections.unmodifiableNavigableMap(m);
    }

    /** The grid's rows: the configured tenors resolved for today. */
    public TenorLadder ladder(int pair) {
        return ladders.computeIfAbsent(pair, p -> TenorLadder.resolve(p, tradeDate(), tenors, dates));
    }

    public int bookCount() {
        int n = spot.size();
        for (NavigableMap<Integer, Long> m : outrights.values()) {
            n += m.size();
        }
        return n;
    }
}
