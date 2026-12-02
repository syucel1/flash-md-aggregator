package com.turing.md.client;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.Prices;
import com.turing.md.common.ProductType;
import com.turing.md.common.Side;
import com.turing.md.common.forward.ForwardCurve;
import com.turing.md.common.forward.OutrightMath;

import java.util.HashMap;
import java.util.Map;

/**
 * Forward points curves rebuilt from the aggregated books themselves: for each outright book,
 * points = outright best - spot best, per side, under the client's profile. Interpolation for
 * broken dates comes from {@link ForwardCurve}.
 *
 * <p>When spot moves every outright's points move with it, so the client calls {@link #onBook} for
 * the pair's outright books after a spot change too.
 *
 * <p>Implied from the aggregated market, so points from different venues mix here - which is what
 * a quant wants for a curve, and exactly what the normaliser must not do when building a single
 * venue's outrights (design doc 01 §5).
 */
final class ForwardCurves {

    private final Map<Integer, ForwardCurve> curves = new HashMap<>();
    private final Map<Integer, long[]> spotBest = new HashMap<>();

    /** Call after a book changed. Returns the pair's curve if it was touched. */
    ForwardCurve onBook(AggBookView book, int spotDate) {
        long key = book.instrument();
        int pair = InstrumentKey.ccyPair(key);
        ForwardCurve c = curves.computeIfAbsent(pair, p -> new ForwardCurve(p, spotDate));
        if (c.spotDate() != spotDate) {
            c.roll(spotDate, 0);
        }
        long bid = book.best(Side.BID);
        long ask = book.best(Side.ASK);
        if (InstrumentKey.product(key) == ProductType.SPOT) {
            if (InstrumentKey.valueDate(key) == spotDate) {
                long[] s = spotBest.computeIfAbsent(pair, p -> new long[2]);
                s[0] = bid;
                s[1] = ask;
            }
            return c;
        }
        long[] spot = spotBest.get(pair);
        int vd = InstrumentKey.valueDate(key);
        if (spot == null || (Prices.isNull(bid) && Prices.isNull(ask))) {
            c.remove(vd);
            return c;
        }
        c.put(vd, OutrightMath.points(bid, spot[0]), OutrightMath.points(ask, spot[1]), book.tsAgg());
        return c;
    }

    ForwardCurve curve(int pair) {
        return curves.get(pair);
    }

    /** Trade date roll: points against yesterday's spot are meaningless. */
    void clear() {
        curves.clear();
        spotBest.clear();
    }
}
