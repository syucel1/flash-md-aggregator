package com.turing.md.adapter;

import com.turing.md.common.CcyPair;

import java.util.HashMap;
import java.util.Map;

/**
 * Venue symbol &lt;-&gt; currency pair. Explicit mappings from config win; otherwise the common
 * spellings ("EUR/USD", "EURUSD", "EUR-USD") are parsed. Used at subscription time and by the
 * normaliser; the adapter itself passes symbols through untouched.
 */
public final class SymbolMapper {

    private final Map<String, Integer> toPair = new HashMap<>();
    private final Map<Integer, String> toSymbol = new HashMap<>();
    private final Map<String, Boolean> inverted = new HashMap<>();
    private final String defaultFormat;

    /** @param defaultFormat "SLASH" (EUR/USD) or "PLAIN" (EURUSD), used for pairs without an explicit mapping */
    public SymbolMapper(String defaultFormat) {
        this.defaultFormat = defaultFormat == null ? "SLASH" : defaultFormat.toUpperCase();
    }

    /** {@code invert} = the venue quotes this symbol the other way round from market convention. */
    public SymbolMapper map(String venueSymbol, int ccyPair, boolean invert) {
        toPair.put(venueSymbol, ccyPair);
        toSymbol.put(ccyPair, venueSymbol);
        inverted.put(venueSymbol, invert);
        return this;
    }

    public int ccyPair(String venueSymbol) {
        Integer p = toPair.get(venueSymbol);
        if (p != null) {
            return inverted.get(venueSymbol) ? CcyPair.invert(p) : p;
        }
        return CcyPair.parse(venueSymbol);
    }

    public boolean isInverted(String venueSymbol) {
        return inverted.getOrDefault(venueSymbol, false);
    }

    public String venueSymbol(int ccyPair) {
        String s = toSymbol.get(ccyPair);
        if (s != null) {
            return s;
        }
        return "PLAIN".equals(defaultFormat) ? CcyPair.toString(ccyPair) : CcyPair.toSlashString(ccyPair);
    }
}
