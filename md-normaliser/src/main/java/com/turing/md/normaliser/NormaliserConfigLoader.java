package com.turing.md.normaliser;

import com.turing.md.adapter.SymbolMapper;
import com.turing.md.common.CcyPair;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.ConfigNode;
import com.turing.md.common.config.SourcesConfig;

import java.nio.file.Path;
import java.util.Map;

/**
 * {@link NormaliserConfig} from config. Venue sections are shared with {@link SourcesConfig};
 * the normaliser reads its own keys from them:
 *
 * <pre>
 * calendars: classpath            # or a directory of CCY.txt files
 * venues:
 *   - id: 1
 *     name: LSEG
 *     symbolFormat: SLASH         # SLASH (EUR/USD) or PLAIN (EURUSD)
 *     sizeMultiplier: 1
 *     symbols:                    # explicit mappings where the venue is creative
 *       "EURUSD.SPOT": EURUSD
 *     tenorAliases: {1MO: 1M}     # venue tenor codes we don't read natively
 * normaliser:
 *   heartbeatIntervalMs: 100
 *   offMarketBps: 100
 *   priceScales: {USDJPY: 4}
 *   spotRefMaxAgeMs: 2000         # points-only forwards against an older venue spot are INDICATIVE
 * </pre>
 */
public final class NormaliserConfigLoader {

    private NormaliserConfigLoader() {
    }

    public static HolidayCalendars calendars(ConfigNode root) {
        String where = root.get("calendars").asString("classpath");
        return "classpath".equals(where) ? HolidayCalendars.bundled() : HolidayCalendars.fromDirectory(Path.of(where));
    }

    public static NormaliserConfig load(ConfigNode root, SourcesConfig sources) {
        NormaliserConfig cfg = new NormaliserConfig(sources.sources(), calendars(root), new TradeDateClock());
        for (SourcesConfig.VenueEntry v : sources.venueEntries()) {
            ConfigNode n = v.node();
            SymbolMapper symbols = new SymbolMapper(n.get("symbolFormat").asString("SLASH"));
            for (Map.Entry<String, String> m : n.get("symbols").asStringMap().entrySet()) {
                symbols.map(m.getKey(), parsePair(n.get("symbols").get(m.getKey()), m.getValue()), false);
            }
            VenueRules rules = new VenueRules(v.id(), v.name(), symbols, n.get("sizeMultiplier").asLong(1));
            for (Map.Entry<String, String> a : n.get("tenorAliases").asStringMap().entrySet()) {
                try {
                    TenorCodes.parse(a.getValue());
                } catch (IllegalArgumentException e) {
                    throw new ConfigException(n.get("tenorAliases").get(a.getKey()).path() + ": " + e.getMessage(), e);
                }
                rules.tenorAlias(a.getKey(), a.getValue());
            }
            for (SourcesConfig.SourceEntry s : v.sources()) {
                if (!s.lpName().isEmpty()) {
                    rules.lp(s.lpName(), s.info().sourceId());
                }
            }
            cfg.venue(rules);
        }
        ConfigNode n = root.get("normaliser");
        cfg.heartbeatIntervalMillis(n.get("heartbeatIntervalMs").asLong(100)).offMarketBps(n.get("offMarketBps").asInt(100))
                .spotRefMaxAgeMillis(n.get("spotRefMaxAgeMs").asLong(2_000));
        for (Map.Entry<String, String> e : n.get("priceScales").asStringMap().entrySet()) {
            ConfigNode at = n.get("priceScales").get(e.getKey());
            try {
                cfg.priceScale(parsePair(at, e.getKey()), Integer.parseInt(e.getValue().trim()));
            } catch (NumberFormatException ex) {
                throw new ConfigException(at.path() + ": expected a number of decimals", ex);
            }
        }
        return cfg;
    }

    private static int parsePair(ConfigNode at, String text) {
        try {
            return CcyPair.parse(text);
        } catch (IllegalArgumentException e) {
            throw new ConfigException(at.path() + ": " + e.getMessage(), e);
        }
    }
}
