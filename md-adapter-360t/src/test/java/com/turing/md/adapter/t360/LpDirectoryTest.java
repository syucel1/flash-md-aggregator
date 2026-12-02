package com.turing.md.adapter.t360;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LpDirectoryTest {

    @Test
    void parsesSeveralIdsPerLp() {
        Map<String, String> m = LpDirectory.parse(" BANKA.LDN=BankA, BANKA.NY = BankA ,BNKB=BankB,");
        assertEquals(3, m.size());
        LpDirectory d = new LpDirectory(m, id -> { });
        assertEquals(Set.of("BANKA.LDN", "BANKA.NY"), d.venueIdsFor("BankA"));
        assertEquals("BankB", d.resolve("BNKB"));
    }

    @Test
    void badSpecs() {
        assertThrows(IllegalArgumentException.class, () -> LpDirectory.parse("BANKA"));
        assertThrows(IllegalArgumentException.class, () -> LpDirectory.parse("=BankA"));
        assertThrows(IllegalArgumentException.class, () -> LpDirectory.parse("BANKA="));
        assertThrows(IllegalArgumentException.class, () -> LpDirectory.parse("X=BankA,X=BankB"));
        assertEquals(1, LpDirectory.parse("X=BankA,X=BankA").size(), "same mapping twice is harmless");
    }

    @Test
    void unknownIdsAreReportedOnce() {
        List<String> reported = new ArrayList<>();
        LpDirectory d = new LpDirectory(Map.of("BNKB", "BankB"), reported::add);
        assertNull(d.resolve("WHO"));
        assertNull(d.resolve("WHO"));
        assertNull(d.resolve("ELSE"));
        assertEquals(List.of("WHO", "ELSE"), reported);
        assertEquals(Set.of("WHO", "ELSE"), d.unknownSeen());
    }

    @Test
    void emptyMapPassesThroughButNeverBlank() {
        LpDirectory d = new LpDirectory(Map.of(), id -> { });
        assertTrue(d.passThrough());
        assertEquals("ANY.BANK", d.resolve("ANY.BANK"));
        assertNull(d.resolve(""));
        assertNull(d.resolve(null));
    }
}
