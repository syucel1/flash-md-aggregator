package com.turing.md.adapter;

import com.turing.md.common.CcyPair;
import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.ConfigNode;
import com.turing.md.common.config.SimpleYaml;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VenueConfigsTest {

    private static final String YAML = String.join("\n",
            "venues:",
            "  - id: 1",
            "    name: LSEG",
            "    symbolFormat: SLASH",
            "    subscribe: [EURUSD, USDJPY]",
            "    symbols:",
            "      USDCNH: \"CNH/USD!\"",
            "    connection:",
            "      host: fix.example",
            "      port: 4501",
            "      senderCompId: TURINGMD",
            "      targetCompId: LSEGMATCH",
            "    adapter:",
            "      type: lseg",
            "      marketDepth: 5",
            "  - id: 2",
            "    name: OTHER",
            "");

    private static ConfigNode venue(int i) {
        return SimpleYaml.parse(YAML).get("venues").list().get(i);
    }

    @Test
    void connectionAndAdapterProperties() {
        VenueConfig c = VenueConfigs.from(1, "LSEG", venue(0));
        assertEquals("fix.example", c.host());
        assertEquals(4501, c.port());
        assertEquals("LSEGMATCH", c.targetCompId());
        assertEquals(30, c.heartbeatSeconds());
        assertEquals(5, c.intProperty("marketDepth", 0));
        assertEquals("lseg", VenueConfigs.adapterType(c));
    }

    @Test
    void missingConnectionIsAConfigError() {
        ConfigException e = assertThrows(ConfigException.class, () -> VenueConfigs.from(2, "OTHER", venue(1)));
        assertTrue(e.getMessage().contains("connection"));
    }

    @Test
    void typeDefaultsToTheVenueName() {
        VenueConfig c = new VenueConfig(3, "Sim", "h", 1, "a", "b", 30, java.util.Map.of());
        assertEquals("sim", VenueConfigs.adapterType(c));
    }

    @Test
    void subscriptionsAndSymbology() {
        SubscriptionSet subs = VenueConfigs.subscriptions(venue(0));
        assertEquals(2, subs.size());
        assertTrue(subs.contains(Subscription.spot("USDJPY")));
        assertEquals(0, VenueConfigs.subscriptions(venue(1)).size());

        SymbolMapper m = VenueConfigs.symbolMapper(venue(0));
        assertEquals("EUR/USD", m.venueSymbol(CcyPair.parse("EURUSD")));
        assertEquals("CNH/USD", m.venueSymbol(CcyPair.parse("USDCNH")));
        assertTrue(m.isInverted("CNH/USD"));
    }
}
