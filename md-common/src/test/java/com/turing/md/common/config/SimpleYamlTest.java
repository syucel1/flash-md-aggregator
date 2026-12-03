package com.turing.md.common.config;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimpleYamlTest {

    private static final String DOC = String.join("\n",
            "# top comment",
            "queues: ./queues   # trailing comment",
            "name: \"quoted # not a comment\"",
            "other: 'it''s'",
            "empty:",
            "flags: [a, b, \"c, d\"]",
            "scales: {USDJPY: 4, EURUSD: 6}",
            "venues:",
            "  - id: 1",
            "    name: LSEG",
            "    sources:",
            "      - name: LSEG",
            "        priority: 10",
            "  - id: 2",
            "    name: 360T",
            "    sources:",
            "    - name: 360T:BankA",
            "      lp: BankA",
            "engine:",
            "  maxDepth: 20",
            "  pairs:",
            "    - EURUSD",
            "    - GBPUSD",
            "");

    @Test
    void parsesTheSubsetWeUse() {
        ConfigNode root = SimpleYaml.parse(DOC);
        assertEquals("./queues", root.get("queues").asString());
        assertEquals("quoted # not a comment", root.get("name").asString());
        assertEquals("it's", root.get("other").asString());
        assertTrue(root.get("empty").isMissing());
        assertEquals(List.of("a", "b", "c, d"), root.get("flags").asStringList());
        assertEquals(Map.of("USDJPY", "4", "EURUSD", "6"), root.get("scales").asStringMap());
        List<ConfigNode> venues = root.get("venues").list();
        assertEquals(2, venues.size());
        assertEquals(1, venues.get(0).get("id").asInt());
        assertEquals(10, venues.get(0).get("sources").list().get(0).get("priority").asInt());
        assertEquals("BankA", venues.get(1).get("sources").list().get(0).get("lp").asString());
        assertEquals(20, root.get("engine").get("maxDepth").asInt());
        assertEquals(List.of("EURUSD", "GBPUSD"), root.get("engine").get("pairs").asStringList());
        assertEquals(List.of("queues", "name", "other", "empty", "flags", "scales", "venues", "engine"), root.keys());
    }

    @Test
    void errorsNameTheLineOrPath() {
        ConfigException e = assertThrows(ConfigException.class, () -> SimpleYaml.parse("a: 1\n  b: 2\n"));
        assertTrue(e.getMessage().contains(":2:"), e.getMessage());
        e = assertThrows(ConfigException.class, () -> SimpleYaml.parse("a: 1\na: 2\n"));
        assertTrue(e.getMessage().contains("duplicate key"), e.getMessage());
        e = assertThrows(ConfigException.class, () -> SimpleYaml.parse("a:\n\t- x\n"));
        assertTrue(e.getMessage().contains("tabs"), e.getMessage());
        ConfigNode root = SimpleYaml.parse(DOC);
        e = assertThrows(ConfigException.class, () -> root.get("venues").list().get(1).get("name").asInt());
        assertEquals("venues[1].name: expected a whole number, got '360T'", e.getMessage());
        e = assertThrows(ConfigException.class, () -> root.get("engine").require("shards"));
        assertEquals("engine.shards: required", e.getMessage());
    }

    @Test
    void typedGettersAndDefaults() {
        ConfigNode n = SimpleYaml.parse("big: 1_000_000\nyes: on\nkind: full-amount\n");
        assertEquals(1_000_000, n.get("big").asLong());
        assertTrue(n.get("yes").asBoolean());
        assertFalse(n.get("missing").asBoolean(false));
        assertEquals(7, n.get("missing").asInt(7));
        assertEquals(com.turing.md.common.LiquidityType.FULL_AMOUNT, n.get("kind").asEnum(com.turing.md.common.LiquidityType.class));
        assertTrue(SimpleYaml.parse("").keys().isEmpty());
    }
}
