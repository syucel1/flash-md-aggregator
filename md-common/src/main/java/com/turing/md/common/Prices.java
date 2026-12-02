package com.turing.md.common;

import java.math.RoundingMode;

/**
 * Prices as scaled longs: {@code 1.053125} at scale 6 is {@code 1_053_125}.
 *
 * <p>Nothing on the hot path uses {@code double} or {@code BigDecimal}. Parsing works straight
 * off a {@link CharSequence} (FIX field values, config text) or a decimal mantissa/exponent pair
 * (what binary venue protocols and our raw events carry). Rounding is explicit; the default for
 * market data is HALF_EVEN, the VWAP views round against the trader (see engine).
 */
public final class Prices {

    /** Sentinel for "no price". Never a valid market price. */
    public static final long NULL = Long.MIN_VALUE;

    private Prices() {
    }

    public static boolean isNull(long price) {
        return price == NULL;
    }

    /**
     * Parses a plain decimal ("1.05312", "-0.00045", "151.2") to {@code scale} decimals.
     * Extra digits are rounded HALF_EVEN. No exponent notation, no thousands separators.
     */
    public static long parse(CharSequence s, int scale) {
        return parse(s, 0, s.length(), scale, RoundingMode.HALF_EVEN);
    }

    public static long parse(CharSequence s, int from, int to, int scale, RoundingMode rounding) {
        if (from >= to) {
            throw new NumberFormatException("empty price");
        }
        int i = from;
        boolean negative = false;
        char first = s.charAt(i);
        if (first == '-' || first == '+') {
            negative = first == '-';
            i++;
        }
        long mantissa = 0;
        int fractionDigits = -1;
        int digits = 0;
        for (; i < to; i++) {
            char c = s.charAt(i);
            if (c == '.') {
                if (fractionDigits >= 0) {
                    throw new NumberFormatException("two decimal points in '" + s.subSequence(from, to) + "'");
                }
                fractionDigits = 0;
                continue;
            }
            if (c < '0' || c > '9') {
                throw new NumberFormatException("bad character '" + c + "' in '" + s.subSequence(from, to) + "'");
            }
            if (digits >= 18) {
                throw new NumberFormatException("too many digits in '" + s.subSequence(from, to) + "'");
            }
            mantissa = mantissa * 10 + (c - '0');
            if (mantissa != 0 || fractionDigits >= 0) {
                digits++;
            }
            if (fractionDigits >= 0) {
                fractionDigits++;
            }
        }
        if (fractionDigits < 0) {
            fractionDigits = 0;
        }
        long v = fromDecimal(mantissa, -fractionDigits, scale, rounding);
        return negative ? -v : v;
    }

    /**
     * Converts {@code mantissa * 10^exponent} to a long scaled by {@code 10^scale}.
     * E.g. mantissa 105312, exponent -5, scale 6 -> 1053120.
     */
    public static long fromDecimal(long mantissa, int exponent, int scale, RoundingMode rounding) {
        int shift = exponent + scale;
        if (shift >= 0) {
            long mult = PriceScale.pow10(shift);
            long r = mantissa * mult;
            if (mantissa != 0 && r / mult != mantissa) {
                throw new ArithmeticException("overflow scaling " + mantissa + "e" + exponent + " to scale " + scale);
            }
            return r;
        }
        long div = PriceScale.pow10(-shift);
        return divide(mantissa, div, rounding);
    }

    /** Integer division with an explicit rounding mode (only the modes we use are supported). */
    public static long divide(long value, long divisor, RoundingMode rounding) {
        long q = value / divisor;
        long r = value % divisor;
        if (r == 0) {
            return q;
        }
        int signum = (value < 0) ^ (divisor < 0) ? -1 : 1;
        long absR2 = Math.abs(r) * 2;
        long absD = Math.abs(divisor);
        switch (rounding) {
            case DOWN:
                return q;
            case UP:
                return q + signum;
            case FLOOR:
                return signum < 0 ? q - 1 : q;
            case CEILING:
                return signum > 0 ? q + 1 : q;
            case HALF_UP:
                return absR2 >= absD ? q + signum : q;
            case HALF_DOWN:
                return absR2 > absD ? q + signum : q;
            case HALF_EVEN:
                if (absR2 > absD || (absR2 == absD && (q & 1) != 0)) {
                    return q + signum;
                }
                return q;
            case UNNECESSARY:
                throw new ArithmeticException("rounding necessary for " + value + "/" + divisor);
            default:
                throw new IllegalArgumentException("unsupported rounding " + rounding);
        }
    }

    /** Re-scales a price from one scale to another. */
    public static long rescale(long price, int fromScale, int toScale, RoundingMode rounding) {
        if (fromScale == toScale) {
            return price;
        }
        return fromDecimal(price, -fromScale, toScale, rounding);
    }

    /** Appends the decimal form, always with exactly {@code scale} decimals. No allocation besides the builder growing. */
    public static StringBuilder append(long price, int scale, StringBuilder sb) {
        if (price == NULL) {
            return sb.append("null");
        }
        long abs = price;
        if (price < 0) {
            sb.append('-');
            abs = -price;
        }
        long unit = PriceScale.pow10(scale);
        sb.append(abs / unit);
        if (scale > 0) {
            sb.append('.');
            long frac = abs % unit;
            for (long p = unit / 10; p > 0; p /= 10) {
                sb.append((char) ('0' + (frac / p) % 10));
            }
        }
        return sb;
    }

    public static String toString(long price, int scale) {
        return append(price, scale, new StringBuilder(24)).toString();
    }

    /** For display / logging only. */
    public static double toDouble(long price, int scale) {
        return price == NULL ? Double.NaN : (double) price / PriceScale.pow10(scale);
    }

    /** Midpoint of bid and ask, rounded half-even. */
    public static long mid(long bid, long ask) {
        return divide(bid + ask, 2, RoundingMode.HALF_EVEN);
    }
}
