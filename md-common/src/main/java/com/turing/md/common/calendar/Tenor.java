package com.turing.md.common.calendar;

/**
 * A tenor label as venues send them: ON, TN, SP (spot), SN, SW, 1D, 2W, 1M, 18M, 1Y ...
 * Immutable value; parse once at subscription time, never on the hot path.
 */
public final class Tenor {

    public enum Unit {
        /** Overnight: settles on trade date. */
        ON,
        /** Tom-next: settles T+1. */
        TN,
        SPOT,
        /** Spot-next: first good day after spot. */
        SN,
        DAY,
        WEEK,
        MONTH,
        YEAR,
        /** Non standard date; the value date comes from the venue. */
        BROKEN
    }

    public static final Tenor ON = new Tenor(Unit.ON, 0, "ON");
    public static final Tenor TN = new Tenor(Unit.TN, 0, "TN");
    public static final Tenor SPOT = new Tenor(Unit.SPOT, 0, "SP");
    public static final Tenor SN = new Tenor(Unit.SN, 0, "SN");
    public static final Tenor BROKEN = new Tenor(Unit.BROKEN, 0, "BROKEN");

    private final Unit unit;
    private final int amount;
    private final String code;

    private Tenor(Unit unit, int amount, String code) {
        this.unit = unit;
        this.amount = amount;
        this.code = code;
    }

    public static Tenor of(Unit unit, int amount) {
        switch (unit) {
            case DAY:
                return new Tenor(unit, amount, amount + "D");
            case WEEK:
                return new Tenor(unit, amount, amount + "W");
            case MONTH:
                return new Tenor(unit, amount, amount + "M");
            case YEAR:
                return new Tenor(unit, amount, amount + "Y");
            default:
                throw new IllegalArgumentException(unit + " has no amount");
        }
    }

    /** Case insensitive. "SW" is accepted as 1W, "SPOT"/"0D" as spot. */
    public static Tenor parse(String s) {
        String t = s.trim().toUpperCase();
        switch (t) {
            case "ON":
            case "O/N":
                return ON;
            case "TN":
            case "T/N":
            case "TOM":
                return TN;
            case "SP":
            case "SPOT":
            case "0D":
                return SPOT;
            case "SN":
            case "S/N":
                return SN;
            case "SW":
                return of(Unit.WEEK, 1);
            case "BROKEN":
            case "BD":
                return BROKEN;
            default:
                break;
        }
        if (t.length() < 2) {
            throw new IllegalArgumentException("not a tenor: '" + s + "'");
        }
        char u = t.charAt(t.length() - 1);
        int n;
        try {
            n = Integer.parseInt(t.substring(0, t.length() - 1));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a tenor: '" + s + "'", e);
        }
        if (n <= 0) {
            throw new IllegalArgumentException("tenor amount must be positive: '" + s + "'");
        }
        switch (u) {
            case 'D':
                return of(Unit.DAY, n);
            case 'W':
                return of(Unit.WEEK, n);
            case 'M':
                return of(Unit.MONTH, n);
            case 'Y':
                return of(Unit.YEAR, n);
            default:
                throw new IllegalArgumentException("not a tenor: '" + s + "'");
        }
    }

    public Unit unit() {
        return unit;
    }

    public int amount() {
        return amount;
    }

    public String code() {
        return code;
    }

    /** ON and TN settle before spot. */
    public boolean isPreSpot() {
        return unit == Unit.ON || unit == Unit.TN;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Tenor other)) {
            return false;
        }
        // 12M and 1Y are different labels for different conventions on some venues, keep them distinct
        return unit == other.unit && amount == other.amount;
    }

    @Override
    public int hashCode() {
        return unit.hashCode() * 31 + amount;
    }

    @Override
    public String toString() {
        return code;
    }
}
