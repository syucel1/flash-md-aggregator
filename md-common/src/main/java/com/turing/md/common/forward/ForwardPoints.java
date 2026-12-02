package com.turing.md.common.forward;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Currencies;
import com.turing.md.common.PriceScale;
import com.turing.md.common.Prices;

import java.math.RoundingMode;

/**
 * Forward point conventions. Inside the platform points are a price difference in the pair's
 * own scaled long (outright = spot + points, same scale: design doc 01 §2). Humans and venues talk
 * in pips: EURUSD 1M "+12.35" means +0.001235. This class converts between the two.
 *
 * <p>A pip is 10^-4 of the quote currency, 10^-2 for JPY / HUF / KRW quoted pairs. Points are
 * shown with pipette precision (one more decimal); finer precision from the venue is kept in the
 * scaled value, only display rounds.
 */
public final class ForwardPoints {

    private ForwardPoints() {
    }

    /** Decimal places of one pip for the pair. */
    public static int pipDecimals(int ccyPair) {
        int q = CcyPair.quote(ccyPair);
        return q == Currencies.JPY || q == Currencies.HUF || q == Currencies.KRW ? 2 : 4;
    }

    /** Scaled value of one pip, e.g. 100 for EURUSD at scale 6. */
    public static long pipUnits(int ccyPair, int scale) {
        int d = scale - pipDecimals(ccyPair);
        if (d < 0) {
            throw new IllegalArgumentException(CcyPair.toString(ccyPair) + ": scale " + scale + " finer than a pip is needed");
        }
        return PriceScale.pow10(d);
    }

    /** Points in pips (display / analytics only, not for arithmetic on prices). */
    public static double toPips(long points, int ccyPair, int scale) {
        if (Prices.isNull(points)) {
            return Double.NaN;
        }
        return (double) points / pipUnits(ccyPair, scale);
    }

    /**
     * Pips as venues send them (mantissa / 10^exponent pips, e.g. 1235 / -2 = 12.35 pips) to scaled
     * points, rounded half-even to the scale.
     */
    public static long fromPips(long mantissa, int exponent, int ccyPair, int scale) {
        // pips * 10^(scale - pipDecimals) = mantissa * 10^(exponent + scale - pipDecimals)
        int shift = exponent + scale - pipDecimals(ccyPair);
        return Prices.fromDecimal(mantissa, shift, 0, RoundingMode.HALF_EVEN);
    }

    /** "+12.35" / "-0.4" / "0.0": signed, pipette precision. */
    public static String format(long points, int ccyPair, int scale) {
        if (Prices.isNull(points)) {
            return "-";
        }
        long pip = pipUnits(ccyPair, scale);
        // to pipettes (1/10 pip), half away from zero
        long tenths = Prices.divide(points * 10, pip, RoundingMode.HALF_UP);
        long abs = Math.abs(tenths);
        StringBuilder sb = new StringBuilder(10);
        sb.append(tenths > 0 ? '+' : tenths < 0 ? '-' : ' ');
        sb.append(abs / 10).append('.').append(abs % 10);
        return sb.toString().trim();
    }
}
