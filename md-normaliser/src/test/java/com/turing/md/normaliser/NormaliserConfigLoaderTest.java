package com.turing.md.normaliser;

import com.turing.md.common.CcyPair;
import com.turing.md.common.SourceIds;
import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.ConfigNode;
import com.turing.md.common.config.SimpleYaml;
import com.turing.md.common.config.SourcesConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NormaliserConfigLoaderTest {

    private static final String YAML = String.join("\n",
            "calendars: classpath",
            "venues:",
            "  - id: 1",
            "    name: LSEG",
            "    symbols:",
            "      \"EURUSD.SPOT\": EURUSD",
            "  - id: 2",
            "    name: 360T",
            "    symbolFormat: PLAIN",
            "    sizeMultiplier: 1000000",
            "    sources:",
            "      - lp: BankA",
            "        lpSlot: 1",
            "        lpId: 7",
            "        liquidity: FULL_AMOUNT",
            "normaliser:",
            "  heartbeatIntervalMs: 50",
            "  offMarketBps: 30",
            "  priceScales: {USDJPY: 3}",
            "");

    @Test
    void loadsVenueRulesAndSettings() {
        ConfigNode root = SimpleYaml.parse(YAML);
        NormaliserConfig cfg = NormaliserConfigLoader.load(root, SourcesConfig.from(root));
        assertEquals(50_000_000L, cfg.heartbeatIntervalNanos());
        assertEquals(30, cfg.offMarketBps());
        assertEquals(3, cfg.priceScale(CcyPair.parse("USDJPY")));
        assertEquals(6, cfg.priceScale(CcyPair.parse("EURUSD")));
        VenueRules lseg = cfg.venue(1);
        assertEquals(CcyPair.parse("EURUSD"), lseg.symbols().ccyPair("EURUSD.SPOT"));
        VenueRules t360 = cfg.venue(2);
        assertEquals(1_000_000, t360.sizeMultiplier());
        assertEquals(SourceIds.of(2, 1), t360.sourceFor("BankA"));
        assertEquals("GBPUSD", t360.symbols().venueSymbol(CcyPair.parse("GBPUSD")));
    }

    @Test
    void badPairNamesThePath() {
        String bad = YAML.replace("{USDJPY: 3}", "{USDXXX: 3}");
        ConfigNode root = SimpleYaml.parse(bad);
        ConfigException e = assertThrows(ConfigException.class, () -> NormaliserConfigLoader.load(root, SourcesConfig.from(root)));
        assertTrue(e.getMessage().startsWith("normaliser.priceScales.USDXXX"), e.getMessage());
    }
}
