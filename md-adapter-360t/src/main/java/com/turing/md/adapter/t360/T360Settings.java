package com.turing.md.adapter.t360;

import com.turing.md.adapter.VenueConfig;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 360T dialect switches from the venue's {@code adapter:} block. The values that are venue specific
 * (which tag carries the provider, the request-side size field) are configurable because they get
 * confirmed in certification (design OQ-8), not because we expect them to change afterwards.
 *
 * <pre>
 *   adapter:
 *     type: 360t
 *     lpSource: PARTY            # PARTY (453 group, role lpRole) or TAG (lpTag on entry / message)
 *     lpRole: 35                 # PartyRole LiquidityProvider
 *     lpTag: 0                   # with lpSource TAG
 *     lpMap: "BANKA.LDN=BankA, BNKB=BankB"
 *     quoteValidityMs: 2000      # when ladders carry no ExpireTime
 *     firmConditions: A          # QuoteCondition (276) values that are firm; others are dropped
 *     quoteSizes: 1m, 5m, 10m
 *     sizesTag: 0                # custom request tag carrying the size list (0 = not sent)
 *     providersInRequest: false  # name the mapped providers in the 35=V Parties block
 *     quietLpMs: 30000           # LP stream with no ladder for this long is reported
 * </pre>
 */
public record T360Settings(LpSource lpSource, int lpRole, int lpTag, Map<String, String> lpMap, long quoteValidityNanos,
                           Set<Character> firmConditions, QuoteSizes quoteSizes, int sizesTag, boolean providersInRequest,
                           long quietLpNanos) {

    public enum LpSource {
        PARTY,
        TAG
    }

    public T360Settings {
        if (lpSource == LpSource.TAG && lpTag <= 0) {
            throw new IllegalArgumentException("lpSource TAG needs lpTag");
        }
        if (quoteValidityNanos < 0 || quietLpNanos <= 0) {
            throw new IllegalArgumentException("quoteValidityMs must be >= 0 and quietLpMs > 0");
        }
        if (firmConditions.isEmpty()) {
            throw new IllegalArgumentException("firmConditions can't be empty: nothing would ever be firm");
        }
        lpMap = Map.copyOf(lpMap);
        firmConditions = Set.copyOf(firmConditions);
    }

    public static T360Settings from(VenueConfig c) {
        LpSource src;
        try {
            src = LpSource.valueOf(c.property("lpSource", "PARTY").trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("lpSource must be PARTY or TAG, got " + c.property("lpSource", ""), e);
        }
        Set<Character> firm = new LinkedHashSet<>();
        for (String s : c.property("firmConditions", "A").split(",")) {
            String v = s.trim();
            if (v.length() == 1) {
                firm.add(v.charAt(0));
            } else if (!v.isEmpty()) {
                throw new IllegalArgumentException("firmConditions: '" + v + "' is not a single QuoteCondition char");
            }
        }
        return new T360Settings(src,
                c.intProperty("lpRole", 35),
                c.intProperty("lpTag", 0),
                LpDirectory.parse(c.property("lpMap", "")),
                c.intProperty("quoteValidityMs", 2000) * 1_000_000L,
                firm,
                QuoteSizes.parse(c.property("quoteSizes", "")),
                c.intProperty("sizesTag", 0),
                c.boolProperty("providersInRequest", false),
                c.intProperty("quietLpMs", 30_000) * 1_000_000L);
    }
}
