package com.turing.md.adapter;

import com.turing.md.common.CcyPair;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.ConfigNode;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Builds a {@link VenueConfig} from a venue block of the aggregator YAML:
 *
 * <pre>
 *   - id: 1
 *     name: LSEG
 *     connection:
 *       host: fix.lseg.example
 *       port: 4501
 *       senderCompId: TURINGMD
 *       targetCompId: LSEGMATCH
 *       heartbeatSeconds: 30
 *     adapter:                 # free form, venue specific; strings only
 *       type: lseg
 *       marketDepth: 0
 *       passwordRef: env:LSEG_FIX_PASSWORD
 * </pre>
 */
public final class VenueConfigs {

    private VenueConfigs() {
    }

    public static VenueConfig from(int venueId, String name, ConfigNode venueNode) {
        ConfigNode conn = venueNode.get("connection");
        if (conn.isMissing()) {
            throw new ConfigException(venueNode.path() + ": venue " + name + " has no connection block");
        }
        Map<String, String> props = new LinkedHashMap<>();
        ConfigNode adapter = venueNode.get("adapter");
        if (!adapter.isMissing()) {
            for (String k : adapter.keys()) {
                ConfigNode v = adapter.get(k);
                if (v.isMap() || v.isList()) {
                    throw new ConfigException(v.path() + ": adapter properties must be plain values");
                }
                props.put(k, v.asString());
            }
        }
        return new VenueConfig(venueId, name,
                conn.require("host").asString(),
                conn.require("port").asInt(),
                conn.require("senderCompId").asString(),
                conn.require("targetCompId").asString(),
                conn.get("heartbeatSeconds").asInt(30),
                props);
    }

    /**
     * Symbology for a venue: {@code symbolFormat} (SLASH / PLAIN) plus optional explicit mappings
     * <pre>
     *   symbols:
     *     EURUSD: "EUR/USD"
     *     USDCNH: "CNH/USD!"   # trailing ! = venue quotes it inverted
     * </pre>
     */
    public static SymbolMapper symbolMapper(ConfigNode venueNode) {
        SymbolMapper m = new SymbolMapper(venueNode.get("symbolFormat").asString("SLASH"));
        ConfigNode symbols = venueNode.get("symbols");
        if (!symbols.isMissing()) {
            for (String pair : symbols.keys()) {
                String venueSymbol = symbols.get(pair).asString();
                boolean invert = venueSymbol.endsWith("!");
                if (invert) {
                    venueSymbol = venueSymbol.substring(0, venueSymbol.length() - 1);
                }
                try {
                    m.map(venueSymbol, CcyPair.parse(pair), invert);
                } catch (IllegalArgumentException e) {
                    throw new ConfigException(symbols.get(pair).path() + ": " + e.getMessage(), e);
                }
            }
        }
        return m;
    }

    /**
     * What a venue should stream:
     * <pre>
     *   subscribe: [EURUSD, GBPUSD, EURUSD.1M]   # spot, or pair.tenor for a single forward
     *   forwards:                                # pairs x tenors, for venues that stream forwards
     *     pairs: [EURUSD, GBPUSD]
     *     tenors: SN, 1W, 1M, 3M                 # default: the platform's TenorSet.DEFAULT
     * </pre>
     * Empty if neither is set.
     */
    public static SubscriptionSet subscriptions(ConfigNode venueNode) {
        Set<Subscription> subs = new LinkedHashSet<>();
        ConfigNode list = venueNode.get("subscribe");
        for (String p : list.asStringList()) {
            try {
                subs.add(Subscription.parse(p));
            } catch (IllegalArgumentException e) {
                throw new ConfigException(list.path() + ": bad subscription " + p + " (" + e.getMessage() + ")", e);
            }
        }
        ConfigNode fwd = venueNode.get("forwards");
        if (!fwd.isMissing()) {
            TenorSet tenors;
            try {
                tenors = fwd.get("tenors").isMissing() ? TenorSet.DEFAULT : TenorSet.parse(fwd.get("tenors").asString());
            } catch (IllegalArgumentException e) {
                throw new ConfigException(fwd.get("tenors").path() + ": " + e.getMessage(), e);
            }
            for (String p : fwd.get("pairs").asStringList()) {
                for (Tenor t : tenors.tenors()) {
                    try {
                        subs.add(Subscription.forward(p, t.code()));
                    } catch (IllegalArgumentException e) {
                        throw new ConfigException(fwd.get("pairs").path() + ": bad pair " + p, e);
                    }
                }
            }
        }
        return SubscriptionSet.of(subs);
    }

    /** {@code adapter.type}, defaulting to the lower-cased venue name. */
    public static String adapterType(VenueConfig config) {
        return config.property("type", config.name().toLowerCase(Locale.ROOT));
    }
}
