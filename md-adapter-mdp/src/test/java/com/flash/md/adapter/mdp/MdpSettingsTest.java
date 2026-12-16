package com.flash.md.adapter.mdp;

import com.flash.md.adapter.VenueConfig;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MdpSettingsTest {

    private static VenueConfig venue(Map<String, String> props) {
        return new VenueConfig(2, "MDP", "localhost", 7000, "FLASHMD", "MDP", 30, props);
    }

    @Test
    void defaults() {
        MdpSettings s = MdpSettings.from(venue(Map.of()));
        assertEquals(MdpSettings.LpSource.PARTY, s.lpSource());
        assertEquals(35, s.lpRole());
        assertEquals(2_000_000_000L, s.quoteValidityNanos());
        assertEquals(Set.of('A'), s.firmConditions());
        assertFalse(s.providersInRequest());
        assertEquals(0, s.quoteSizes().count());
    }

    @Test
    void everythingSet() {
        MdpSettings s = MdpSettings.from(venue(Map.of("lpSource", "TAG", "lpTag", "7600", "lpMap", "X=BankA",
                "quoteValidityMs", "0", "firmConditions", "A,C", "quoteSizes", "1m,5m", "sizesTag", "7601",
                "providersInRequest", "true", "quietLpMs", "10000")));
        assertEquals(7600, s.lpTag());
        assertEquals(Map.of("X", "BankA"), s.lpMap());
        assertEquals(0, s.quoteValidityNanos());
        assertEquals(Set.of('A', 'C'), s.firmConditions());
        assertEquals("1m,5m", s.quoteSizes().format());
        assertEquals(10_000_000_000L, s.quietLpNanos());
    }

    @Test
    void invalid() {
        assertThrows(IllegalArgumentException.class, () -> MdpSettings.from(venue(Map.of("lpSource", "TAG"))));
        assertThrows(IllegalArgumentException.class, () -> MdpSettings.from(venue(Map.of("lpSource", "FAX"))));
        assertThrows(IllegalArgumentException.class, () -> MdpSettings.from(venue(Map.of("firmConditions", "AB"))));
        assertThrows(IllegalArgumentException.class, () -> MdpSettings.from(venue(Map.of("firmConditions", " "))));
        assertThrows(IllegalArgumentException.class, () -> MdpSettings.from(venue(Map.of("quietLpMs", "0"))));
    }
}
