package com.turing.md.common;

/**
 * Quantities are plain longs in units of the base currency (1m EUR = 1_000_000).
 * FX spot has no fractional sizes so no scaling is needed.
 */
public final class Quantities {

    public static final long MILLION = 1_000_000L;

    private Quantities() {
    }

    public static long millions(double m) {
        return Math.round(m * MILLION);
    }

    /** "1.5m", "250k", "12m" style, the way traders read sizes. */
    public static String toShortString(long qty) {
        if (qty == 0) {
            return "0";
        }
        if (qty % MILLION == 0) {
            return (qty / MILLION) + "m";
        }
        if (qty >= MILLION) {
            return Prices.toString(qty / 10_000, 2).replaceAll("0+$", "") + "m";
        }
        if (qty % 1_000 == 0) {
            return (qty / 1_000) + "k";
        }
        return Long.toString(qty);
    }

    /** Parses "5m", "2.5m", "500k" or a plain number. */
    public static long parse(String s) {
        String t = s.trim().toLowerCase();
        if (t.endsWith("m")) {
            return Prices.parse(t.substring(0, t.length() - 1), 6);
        }
        if (t.endsWith("k")) {
            return Prices.parse(t.substring(0, t.length() - 1), 3);
        }
        return Long.parseLong(t.replace("_", "").replace(",", ""));
    }
}
