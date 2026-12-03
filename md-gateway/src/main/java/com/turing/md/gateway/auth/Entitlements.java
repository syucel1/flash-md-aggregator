package com.turing.md.gateway.auth;

import com.turing.md.common.CcyPair;
import com.turing.md.schema.aggregated.FilterProfile;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What a user may see, from the token's {@code ent} claim:
 * <pre>
 *   "ent": {
 *     "pairs": "EURUSD,GBPUSD" | "*",
 *     "composition": true,           // see which source makes up each level
 *     "profiles": "DISPLAY,EFFECTIVE,FIRM_ONLY" | "*",
 *     "maxDepth": 20
 *   }
 * </pre>
 * Missing fields default to the least privilege that still shows a book: no pairs, no composition,
 * EFFECTIVE only, depth 10. "Market view only" (design doc 01) means there is no trading entitlement
 * here at all, just visibility.
 */
public final class Entitlements {

    private final String user;
    private final boolean allPairs;
    private final Set<Integer> pairs;
    private final boolean composition;
    private final Set<FilterProfile> profiles;
    private final int maxDepth;

    public Entitlements(String user, boolean allPairs, Set<Integer> pairs, boolean composition, Set<FilterProfile> profiles,
                        int maxDepth) {
        this.user = user;
        this.allPairs = allPairs;
        this.pairs = Set.copyOf(pairs);
        this.composition = composition;
        this.profiles = profiles.isEmpty() ? EnumSet.noneOf(FilterProfile.class) : EnumSet.copyOf(profiles);
        this.maxDepth = maxDepth;
    }

    /** Everything, for auth: none in dev. */
    public static Entitlements unrestricted(String user, int maxDepth) {
        return new Entitlements(user, true, Set.of(), true, EnumSet.allOf(FilterProfile.class), maxDepth);
    }

    @SuppressWarnings("unchecked")
    public static Entitlements fromClaims(Map<String, Object> claims, int depthCap) {
        Object sub = claims.get("sub");
        if (!(sub instanceof String) || ((String) sub).isBlank()) {
            throw new AuthException("token has no subject");
        }
        Object e = claims.get("ent");
        Map<String, Object> ent = e instanceof Map ? (Map<String, Object>) e : Map.of();

        String pairSpec = asString(ent.get("pairs"), "");
        boolean all = "*".equals(pairSpec.trim());
        Set<Integer> pairs = new HashSet<>();
        if (!all) {
            for (String p : pairSpec.split(",")) {
                if (!p.isBlank()) {
                    try {
                        pairs.add(CcyPair.parse(p.trim()));
                    } catch (IllegalArgumentException ex) {
                        throw new AuthException("bad pair in entitlements: " + p.trim());
                    }
                }
            }
        }
        String profSpec = asString(ent.get("profiles"), "EFFECTIVE");
        Set<FilterProfile> profiles = EnumSet.noneOf(FilterProfile.class);
        if ("*".equals(profSpec.trim())) {
            profiles = EnumSet.allOf(FilterProfile.class);
        } else {
            for (String p : profSpec.split(",")) {
                if (!p.isBlank()) {
                    try {
                        profiles.add(FilterProfile.valueOf(p.trim().toUpperCase(Locale.ROOT)));
                    } catch (IllegalArgumentException ex) {
                        throw new AuthException("bad profile in entitlements: " + p.trim());
                    }
                }
            }
        }
        boolean comp = Boolean.TRUE.equals(ent.get("composition"));
        int depth = depthCap;
        Object md = ent.get("maxDepth");
        if (md instanceof Long) {
            depth = (int) Math.max(1, Math.min(depthCap, (Long) md));
        } else {
            depth = Math.min(depthCap, 10);
        }
        return new Entitlements((String) sub, all, pairs, comp, profiles, depth);
    }

    private static String asString(Object o, String def) {
        return o instanceof String ? (String) o : def;
    }

    public String user() {
        return user;
    }

    public boolean mayView(int ccyPair) {
        return allPairs || pairs.contains(ccyPair);
    }

    public boolean mayUse(FilterProfile p) {
        return profiles.contains(p);
    }

    public boolean mayseeComposition() {
        return composition;
    }

    public int maxDepth() {
        return maxDepth;
    }

    public FilterProfile defaultProfile() {
        if (profiles.contains(FilterProfile.EFFECTIVE)) {
            return FilterProfile.EFFECTIVE;
        }
        return profiles.isEmpty() ? null : profiles.iterator().next();
    }

    @Override
    public String toString() {
        return user + "{pairs=" + (allPairs ? "*" : pairs.size()) + " comp=" + composition + " profiles=" + profiles
                + " depth=" + maxDepth + "}";
    }
}
