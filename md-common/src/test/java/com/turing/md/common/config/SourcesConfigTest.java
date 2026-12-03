package com.turing.md.common.config;

import com.turing.md.common.Firmness;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourcesConfigTest {

    private static final String YAML = String.join("\n",
            "venues:",
            "  - id: 1",
            "    name: LSEG",
            "  - id: 2",
            "    name: 360T",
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
        assertEquals("LSEG", c.venues().name(1));
        SourceInfo lseg = c.sources().require(SourceIds.venueOnly(1));
        assertEquals(LiquidityType.SWEEPABLE, lseg.liquidityType());
        SourceInfo bankA = c.sources().require(SourceIds.of(2, 1));
        assertEquals("360T:BankA", bankA.name());
        assertEquals(7, bankA.lpId());
        assertEquals(Firmness.LAST_LOOK, bankA.firmness());
        assertEquals(3000, bankA.staleAfterMs());
        assertEquals("BankA", c.venue("360t").sources().get(0).lpName());
    }

    @Test
    void lpStreamsNeedASlot() {
        String bad = YAML.replace("lpSlot: 1", "lpSlot: 0");
        ConfigException e = assertThrows(ConfigException.class, () -> SourcesConfig.from(SimpleYaml.parse(bad)));
        assertTrue(e.getMessage().startsWith("venues[1].sources[0].lpSlot"), e.getMessage());
    }
}
