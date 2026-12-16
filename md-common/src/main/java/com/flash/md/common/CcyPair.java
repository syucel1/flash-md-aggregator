package com.flash.md.common;

/**
 * Currency pair packed into an int: {@code base << 16 | quote}, using the ids from {@link Currencies}.
 *
 * <p>Only the market-convention direction is ever used inside the aggregator (EUR/USD, never
 * USD/EUR). Venues that quote the inverse are flipped by the normaliser.
 */
public final class CcyPair {

    public static final int NONE = 0;

    private static final int[] T_PLUS_ONE = {
        of(Currencies.USD, Currencies.CAD),
        of(Currencies.USD, Currencies.TRY),
        of(Currencies.USD, Currencies.RUB),
        of(Currencies.USD, Currencies.PHP),
    };

    private CcyPair() {
    }

    public static int of(int base, int quote) {
        if (base == quote) {
            throw new IllegalArgumentException("base == quote: " + base);
        }
        return (base << 16) | quote;
    }

    public static int of(String base, String quote) {
        return of(Currencies.fromAlpha(base), Currencies.fromAlpha(quote));
    }

    /** Parses "EURUSD", "EUR/USD", "EUR-USD" or "EUR.USD" (case insensitive). */
    public static int parse(CharSequence s) {
        int len = s.length();
        if (len == 6) {
            return of(Currencies.fromAlpha(s, 0), Currencies.fromAlpha(s, 3));
        }
        if (len == 7) {
            char seperator = s.charAt(3);
            if (seperator == '/' || seperator == '-' || seperator == '.' || seperator == '_') {
                return of(Currencies.fromAlpha(s, 0), Currencies.fromAlpha(s, 4));
            }
        }
        throw new IllegalArgumentException("not a currency pair: '" + s + "'");
    }

    public static int base(int pair) {
        return pair >>> 16;
    }

    public static int quote(int pair) {
        return pair & 0xFFFF;
    }

    public static int invert(int pair) {
        return of(quote(pair), base(pair));
    }

    public static boolean hasLeg(int pair, int ccy) {
        return base(pair) == ccy || quote(pair) == ccy;
    }

    public static boolean hasUsdLeg(int pair) {
        return hasLeg(pair, Currencies.USD);
    }

    /** Spot lag in business days: 1 for the T+1 pairs (USD/CAD, USD/TRY, USD/RUB, USD/PHP), else 2. */
    public static int spotLag(int pair) {
        for (int p : T_PLUS_ONE) {
            if (p == pair) {
                return 1;
            }
        }
        return 2;
    }

    public static String toString(int pair) {
        return Currencies.toAlpha(base(pair)) + Currencies.toAlpha(quote(pair));
    }

    /** "EUR/USD" style, used by the GUI and logs. */
    public static String toSlashString(int pair) {
        return Currencies.toAlpha(base(pair)) + '/' + Currencies.toAlpha(quote(pair));
    }

    public static boolean isValid(int pair) {
        return Currencies.isKnown(base(pair)) && Currencies.isKnown(quote(pair)) && base(pair) != quote(pair);
    }
}
