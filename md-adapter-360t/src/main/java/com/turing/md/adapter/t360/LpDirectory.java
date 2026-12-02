package com.turing.md.adapter.t360;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Venue LP identifiers (what 360T puts in PartyID / the provider tag, e.g. "BANKA.LDN") to our LP
 * names (the {@code lp:} of a source in the aggregator config, e.g. "BankA").
 *
 * <p>With an empty map the directory passes ids through untouched (useful in UAT where we don't
 * know the ids yet). Otherwise an unknown id resolves to null: the ladder is dropped, because
 * a stream we can't attribute to a configured source can't be ranked or entitled. Each unknown id
 * is reported once so the log says exactly what to add to {@code lpMap}.
 *
 * <p>Thread safe enough for its use: resolve runs on the FIX thread, the getters are for health.
 */
public final class LpDirectory {

    private final Map<String, String> byVenueId;
    private final Set<String> unknwon = Collections.synchronizedSet(new LinkedHashSet<>());
    private final Consumer<String> onFirstUnknown;

    public LpDirectory(Map<String, String> byVenueId, Consumer<String> onFirstUnknown) {
        this.byVenueId = Map.copyOf(byVenueId);
        this.onFirstUnknown = onFirstUnknown;
    }

    /**
     * Parses {@code "BANKA.LDN=BankA, BANKA.NY=BankA, BNKB=BankB"}. Several venue ids may map to one
     * LP (regional streams of the same bank).
     */
    public static Map<String, String> parse(String spec) {
        Map<String, String> out = new LinkedHashMap<>();
        if (spec == null || spec.isBlank()) {
            return out;
        }
        for (String pair : spec.split(",")) {
            String p = pair.trim();
            if (p.isEmpty()) {
                continue;
            }
            int eq = p.indexOf('=');
            if (eq <= 0 || eq == p.length() - 1) {
                throw new IllegalArgumentException("lpMap entry must be venueId=lpName, got '" + p + "'");
            }
            String id = p.substring(0, eq).trim();
            String name = p.substring(eq + 1).trim();
            String prev = out.put(id, name);
            if (prev != null && !prev.equals(name)) {
                throw new IllegalArgumentException("lpMap: " + id + " mapped twice (" + prev + ", " + name + ")");
            }
        }
        return out;
    }

    public boolean passThrough() {
        return byVenueId.isEmpty();
    }

    /** Our LP name, or null if this venue id isn't configured. Blank id = null too. */
    public String resolve(String venueId) {
        if (venueId == null || venueId.isEmpty()) {
            return null;
        }
        if (byVenueId.isEmpty()) {
            return venueId;
        }
        String name = byVenueId.get(venueId);
        if (name == null && unknwon.add(venueId)) {
            onFirstUnknown.accept(venueId);
        }
        return name;
    }

    /** Venue ids configured for one of our LPs, for subscription requests that name providers. */
    public Set<String> venueIdsFor(String lpName) {
        Set<String> out = new LinkedHashSet<>();
        for (Map.Entry<String, String> e : byVenueId.entrySet()) {
            if (e.getValue().equals(lpName)) {
                out.add(e.getKey());
            }
        }
        return out;
    }

    public Set<String> allVenueIds() {
        return byVenueId.keySet();
    }

    public Set<String> unknownSeen() {
        synchronized (unknwon) {
            return Set.copyOf(unknwon);
        }
    }
}
