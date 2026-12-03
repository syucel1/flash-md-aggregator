package com.turing.md.adapter;

import com.turing.md.common.CcyPair;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorCodes;

/**
 * One thing we want market data for: a pair and a tenor. The tenor is kept in our canonical code
 * ("SP" for spot, "1M", "SN" ...) whatever form it was given in ("M1", "C"), so two configs that
 * say the same thing differently produce equal subscriptions.
 *
 * <p>Forwards are subscribed by tenor, not by date: the venue resolves the date (and we check it,
 * see the normaliser). Broken dates can't be subscribed.
 */
public record Subscription(int ccyPair, String tenor) {

    public static final String SPOT = "SP";

    public Subscription {
        if (!CcyPair.isValid(ccyPair)) {
            throw new IllegalArgumentException("invalid pair " + ccyPair);
        }
        Tenor t = tenor == null || tenor.isBlank() ? Tenor.SPOT : TenorCodes.parse(tenor);
        if (t.unit() == Tenor.Unit.BROKEN) {
            throw new IllegalArgumentException("can't subscribe to a broken date by tenor");
        }
        tenor = t.code();
    }

    public static Subscription spot(String pair) {
        return new Subscription(CcyPair.parse(pair), SPOT);
    }

    public static Subscription forward(String pair, String tenor) {
        return new Subscription(CcyPair.parse(pair), tenor);
    }

    /** "EURUSD" (spot), "EURUSD.1M", "EUR/USD.SN" - the form used in config and on the admin CLI. */
    public static Subscription parse(String s) {
        String t = s.trim();
        int dot = t.lastIndexOf('.');
        if (dot < 0) {
            return spot(t);
        }
        return forward(t.substring(0, dot), t.substring(dot + 1));
    }

    public boolean isSpot() {
        return SPOT.equals(tenor);
    }

    public Tenor tenorValue() {
        return Tenor.parse(tenor);
    }

    @Override
    public String toString() {
        return CcyPair.toString(ccyPair) + "." + tenor;
    }
}
