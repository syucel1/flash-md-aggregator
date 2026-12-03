package com.turing.md.common.calendar;

import java.util.Locale;
import java.util.Map;

/**
 * Venue tenor codes to {@link Tenor}. Venues don't agree on how to say "one month":
 * <ul>
 *   <li>our own / most GUIs: {@code 1M}, {@code SN}, {@code ON}</li>
 *   <li>FIX 4.4 SettlType tenor form: {@code M1}, {@code W2}, {@code D3}, {@code Y1}</li>
 *   <li>FIX SettlType codes: {@code 0} regular (spot), {@code 1} cash (T+0), {@code 2} next day (T+1),
 *       {@code C} spot next, {@code 6} / {@code B} future or broken date (SettlDate carries it)</li>
 * </ul>
 * Plus per venue aliases from config for the odd ones ({@code "1MO": 1M}). Parsing happens once per
 * (venue, symbol, tenor) in the normaliser's instrument cache, never per event.
 */
public final class TenorCodes {

    private TenorCodes() {
    }

    /**
     * @param code    what the venue sent; empty means spot
     * @param aliases venue specific code -&gt; canonical code, may be empty
     * @throws IllegalArgumentException when it can't be read as a tenor
     */
    public static Tenor parse(CharSequence code, Map<String, String> aliases) {
        String c = code.toString().trim().toUpperCase(Locale.ROOT);
        if (c.isEmpty()) {
            return Tenor.SPOT;
        }
        String alias = aliases.get(c);
        if (alias != null) {
            c = alias.trim().toUpperCase(Locale.ROOT);
        }
        Tenor fix = fixSettlType(c);
        if (fix != null) {
            return fix;
        }
        return Tenor.parse(c);
    }

    public static Tenor parse(CharSequence code) {
        return parse(code, Map.of());
    }

    /** FIX SettlType (63) values, or null if it's not one. */
    static Tenor fixSettlType(String c) {
        switch (c) {
            case "0":
                return Tenor.SPOT;
            case "1":
                return Tenor.ON;
            case "2":
                return Tenor.TN;
            case "C":
                return Tenor.SN;
            case "6":
            case "B":
                return Tenor.BROKEN;
            default:
                break;
        }
        // "M1", "W2", "D10", "Y1": unit first. Our own "1M" form is handled by Tenor.parse.
        if (c.length() >= 2 && "DWMY".indexOf(c.charAt(0)) >= 0 && allDigits(c, 1)) {
            return Tenor.parse(c.substring(1) + c.charAt(0));
        }
        return null;
    }

    private static boolean allDigits(String s, int from) {
        for (int i = from; i < s.length(); i++) {
            if (!Character.isDigit(s.charAt(i))) {
                return false;
            }
        }
        return s.length() > from;
    }

    /** Our canonical code for a tenor as FIX 4.4 SettlType wants it on requests: "M1", "W2", "0", "C". */
    public static String toFixSettlType(Tenor t) {
        switch (t.unit()) {
            case SPOT:
                return "0";
            case ON:
                return "1";
            case TN:
                return "2";
            case SN:
                return "C";
            case DAY:
                return "D" + t.amount();
            case WEEK:
                return "W" + t.amount();
            case MONTH:
                return "M" + t.amount();
            case YEAR:
                return "Y" + t.amount();
            case BROKEN:
                return "B";
            default:
                throw new IllegalArgumentException("no SettlType for " + t);
        }
    }
}
