package com.flash.md.normaliser;

import com.flash.md.common.CcyPair;
import com.flash.md.common.SourceIds;
import com.flash.md.common.config.ConfigException;
import com.flash.md.common.config.ConfigNode;
import com.flash.md.common.config.SimpleYaml;
import com.flash.md.common.config.SourcesConfig;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NormaliserConfigLoaderTest {

    private static final String YAML = String.join("\n",
            "calendars: classpath",
            "venues:",
            "  - id: 1",
            "    name: CLOB",
            "    symbols:",
            "      \"EURUSD.SPOT\": EURUSD",
            "  - id: 2",
            "    name: MDP",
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
        VenueRules clob = cfg.venue(1);
        assertEquals(CcyPair.parse("EURUSD"), clob.symbols().ccyPair("EURUSD.SPOT"));
        VenueRules mdp = cfg.venue(2);
        assertEquals(1_000_000, mdp.sizeMultiplier());
        assertEquals(SourceIds.of(2, 1), mdp.sourceFor("BankA"));
        assertEquals("GBPUSD", mdp.symbols().venueSymbol(CcyPair.parse("GBPUSD")));
    }

    @Test
    void badPairNamesThePath() {
        String bad = YAML.replace("{USDJPY: 3}", "{USDXXX: 3}");
        ConfigNode root = SimpleYaml.parse(bad);
        ConfigException e = assertThrows(ConfigException.class, () -> NormaliserConfigLoader.load(root, SourcesConfig.from(root)));
        assertTrue(e.getMessage().startsWith("normaliser.priceScales.USDXXX"), e.getMessage());
    }
}
