package com.flash.md.common.config;

import com.flash.md.common.Firmness;
import com.flash.md.common.LiquidityType;
import com.flash.md.common.SourceIds;
import com.flash.md.common.SourceInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourcesConfigTest {

    private static final String YAML = String.join("\n",
            "venues:",
            "  - id: 1",
            "    name: CLOB",
            "  - id: 2",
            "    name: MDP",
            "    sources:",
            "      - lp: BankA",
            "        lpSlot: 1",
            "        lpId: 7",
            "        liquidity: FULL_AMOUNT",
            "        firmness: LAST_LOOK",
            "        priority: 5",
            "        staleAfterMs: 3000",
            "");

    @Test
    void buildsRegistries() {
        SourcesConfig c = SourcesConfig.from(SimpleYaml.parse(YAML));
        assertEquals("CLOB", c.venues().name(1));
        SourceInfo clob = c.sources().require(SourceIds.venueOnly(1));
        assertEquals(LiquidityType.SWEEPABLE, clob.liquidityType());
        SourceInfo bankA = c.sources().require(SourceIds.of(2, 1));
        assertEquals("MDP:BankA", bankA.name());
        assertEquals(7, bankA.lpId());
        assertEquals(Firmness.LAST_LOOK, bankA.firmness());
        assertEquals(3000, bankA.staleAfterMs());
        assertEquals("BankA", c.venue("mdp").sources().get(0).lpName());
    }

    @Test
    void lpStreamsNeedASlot() {
        String bad = YAML.replace("lpSlot: 1", "lpSlot: 0");
        ConfigException e = assertThrows(ConfigException.class, () -> SourcesConfig.from(SimpleYaml.parse(bad)));
        assertTrue(e.getMessage().startsWith("venues[1].sources[0].lpSlot"), e.getMessage());
    }
}
