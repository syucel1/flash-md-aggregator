package com.turing.md.gateway.auth;

import com.turing.md.common.CcyPair;
import com.turing.md.gateway.json.JsonReader;
import com.turing.md.schema.aggregated.FilterProfile;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntitlementsTest {

    private static Entitlements of(String json) {
        return Entitlements.fromClaims(JsonReader.parseObject(json), 20);
    }

    @Test
    void explicitPairsProfilesAndDepth() {
        Entitlements e = of("{\"sub\":\"alice\",\"ent\":{\"pairs\":\"EURUSD, GBPUSD\",\"composition\":true,"
                + "\"profiles\":\"display,effective\",\"maxDepth\":50}}");
        assertTrue(e.mayView(CcyPair.parse("EURUSD")));
        assertFalse(e.mayView(CcyPair.parse("USDJPY")));
        assertTrue(e.mayUse(FilterProfile.DISPLAY));
        assertFalse(e.mayUse(FilterProfile.FIRM_ONLY));
        assertTrue(e.mayseeComposition());
        assertEquals(20, e.maxDepth(), "capped by the gateway");
        assertEquals(FilterProfile.EFFECTIVE, e.defaultProfile());
    }

    @Test
    void leastPrivilegeDefaults() {
        Entitlements e = of("{\"sub\":\"bob\"}");
        assertFalse(e.mayView(CcyPair.parse("EURUSD")));
        assertFalse(e.mayseeComposition());
        assertEquals(10, e.maxDepth());
        assertEquals(FilterProfile.EFFECTIVE, e.defaultProfile());
    }

    @Test
    void wildcards() {
        Entitlements e = of("{\"sub\":\"ops\",\"ent\":{\"pairs\":\"*\",\"profiles\":\"*\"}}");
        assertTrue(e.mayView(CcyPair.parse("USDTRY")));
        assertTrue(e.mayUse(FilterProfile.FIRM_ONLY));
    }

    @Test
    void noUsableProfile() {
        Entitlements e = new Entitlements("x", true, java.util.Set.of(), false, java.util.Set.of(), 5);
        assertNull(e.defaultProfile());
    }

    @Test
    void rubbishIsRejected() {
        assertThrows(AuthException.class, () -> of("{\"ent\":{}}"));
        assertThrows(AuthException.class, () -> of("{\"sub\":\" \"}"));
        assertThrows(AuthException.class, () -> of("{\"sub\":\"a\",\"ent\":{\"pairs\":\"EURXXXUSD\"}}"));
        assertThrows(AuthException.class, () -> of("{\"sub\":\"a\",\"ent\":{\"profiles\":\"GOLD\"}}"));
        Entitlements.fromClaims(Map.of("sub", "ok"), 20);
    }
}
