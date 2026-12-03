package com.turing.md.client;

import com.turing.md.common.CcyPair;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.ProductType;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorCodes;

/**
 * Which books a client wants, in trader terms. Books are keyed by value date (design doc 01 §3);
 * selectors say "EURUSD 1M" and the client resolves that to today's date - and to tomorrow's
 * after the 17:00 New York roll, without the strategy noticing.
 */
public sealed interface InstrumentSelector {

    /** Spot, whatever today's spot date is. */
    record Spot(int ccyPair) implements InstrumentSelector {
    }

    /** An outright by tenor ("1M", "SN", FIX "M1" accepted). */
    record Outright(int ccyPair, Tenor tenor) implements InstrumentSelector {
        public Outright {
            if (tenor.unit() == Tenor.Unit.SPOT || tenor.unit() == Tenor.Unit.BROKEN) {
                throw new IllegalArgumentException("outright selector needs a forward tenor, got " + tenor);
            }
        }
    }

    /** Every book of a pair: spot and every outright date, broken dates included. */
    record AllOf(int ccyPair) implements InstrumentSelector {
    }

    /** Everything the shards publish. */
    record Any() implements InstrumentSelector {
    }

    static InstrumentSelector spot(String pair) {
        return new Spot(CcyPair.parse(pair));
    }

    static InstrumentSelector outright(String pair, String tenor) {
        return new Outright(CcyPair.parse(pair), TenorCodes.parse(tenor));
    }

    static InstrumentSelector allOf(String pair) {
        return new AllOf(CcyPair.parse(pair));
    }

    static InstrumentSelector any() {
        return new Any();
    }

    /** Pair the selector is about, 0 for {@link Any}. */
    default int pair() {
        if (this instanceof Spot s) {
            return s.ccyPair();
        }
        if (this instanceof Outright o) {
            return o.ccyPair();
        }
        if (this instanceof AllOf a) {
            return a.ccyPair();
        }
        return 0;
    }

    /**
     * Does this selector want the book? {@code outrightDate} is the value date the selector's
     * tenor resolves to today (ignored for other kinds).
     */
    default boolean matches(long instrument, int outrightDate) {
        int pair = InstrumentKey.ccyPair(instrument);
        ProductType product = InstrumentKey.product(instrument);
        if (this instanceof Spot s) {
            return s.ccyPair() == pair && product == ProductType.SPOT;
        }
        if (this instanceof Outright o) {
            return o.ccyPair() == pair && product == ProductType.OUTRIGHT && InstrumentKey.valueDate(instrument) == outrightDate;
        }
        if (this instanceof AllOf a) {
            return a.ccyPair() == pair;
        }
        return true;
    }
}
