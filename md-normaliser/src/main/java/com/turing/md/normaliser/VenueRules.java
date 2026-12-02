package com.turing.md.normaliser;

import com.turing.md.adapter.SymbolMapper;
import com.turing.md.common.SourceIds;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Per-venue normalisation rules, from config.
 *
 * @see NormaliserConfig
 */
public final class VenueRules {

    private final int venueId;
    private final String name;
    private final SymbolMapper symbols;
    private final long sizeMultiplier;
    private final Map<String, Integer> sourceByLp = new HashMap<>();
    private final Map<String, String> tenorAliases = new HashMap<>();

    /**
     * @param sizeMultiplier venue sizes times this = base currency units (1 for most FIX venues,
     *                       1_000_000 for venues that quote in millions)
     */
    public VenueRules(int venueId, String name, SymbolMapper symbols, long sizeMultiplier) {
        if (sizeMultiplier <= 0) {
            throw new IllegalArgumentException("sizeMultiplier must be > 0");
        }
        this.venueId = venueId;
        this.name = name;
        this.symbols = symbols;
        this.sizeMultiplier = sizeMultiplier;
    }

    /** Maps the LP name a multi-bank venue sends with each stream to our source id. */
    public VenueRules lp(String lpName, int sourceId) {
        if (SourceIds.venueId(sourceId) != venueId) {
            throw new IllegalArgumentException("source " + Integer.toHexString(sourceId) + " is not on venue " + venueId);
        }
        sourceByLp.put(lpName, sourceId);
        return this;
    }

    /** Venue tenor code that means one of ours, e.g. "1MO" -&gt; "1M". Keys are upper case. */
    public VenueRules tenorAlias(String venueCode, String ourCode) {
        tenorAliases.put(venueCode.trim().toUpperCase(Locale.ROOT), ourCode.trim());
        return this;
    }

    public Map<String, String> tenorAliases() {
        return tenorAliases;
    }

    public int venueId() {
        return venueId;
    }

    public String name() {
        return name;
    }

    public SymbolMapper symbols() {
        return symbols;
    }

    public long sizeMultiplier() {
        return sizeMultiplier;
    }

    /** Source for an LP name; empty name = the venue itself. Returns {@link SourceIds#NONE} if unknown. */
    int sourceFor(CharSequence lpName) {
        if (lpName.length() == 0) {
            return SourceIds.venueOnly(venueId);
        }
        // small map, only consulted on cache miss in practice (see Normaliser#resolveSource)
        Integer s = sourceByLp.get(lpName.toString());
        return s == null ? SourceIds.NONE : s;
    }
}
