package com.turing.md.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CcyPairTest {

    @Test
    void parsesAllSupportedFormats() {
        int eurusd = CcyPair.of(Currencies.EUR, Currencies.USD);
        assertEquals(eurusd, CcyPair.parse("EURUSD"));
        assertEquals(eurusd, CcyPair.parse("eur/usd"));
        assertEquals(eurusd, CcyPair.parse("EUR-USD"));
        assertEquals(eurusd, CcyPair.parse("EUR.USD"));
        assertEquals(eurusd, CcyPair.parse("EUR_USD"));
    }

    @Test
    void roundTripsToString() {
        int p = CcyPair.parse("USDJPY");
        assertEquals("USDJPY", CcyPair.toString(p));
        assertEquals("USD/JPY", CcyPair.toSlashString(p));
        assertEquals(Currencies.USD, CcyPair.base(p));
        assertEquals(Currencies.JPY, CcyPair.quote(p));
        assertEquals("JPYUSD", CcyPair.toString(CcyPair.invert(p)));
    }

    @Test
    void rejectsGarbage() {
        assertThrows(IllegalArgumentException.class, () -> CcyPair.parse("EURUS"));
        assertThrows(IllegalArgumentException.class, () -> CcyPair.parse("EUR|USD"));
        assertThrows(IllegalArgumentException.class, () -> CcyPair.parse("XXXUSD"));
        assertThrows(IllegalArgumentException.class, () -> CcyPair.of("USD", "USD"));
    }

    @Test
    void spotLagIsOneForTheUsualSuspects() {
        assertEquals(1, CcyPair.spotLag(CcyPair.parse("USDCAD")));
        assertEquals(1, CcyPair.spotLag(CcyPair.parse("USDTRY")));
        assertEquals(1, CcyPair.spotLag(CcyPair.parse("USDRUB")));
        assertEquals(1, CcyPair.spotLag(CcyPair.parse("USDPHP")));
        assertEquals(2, CcyPair.spotLag(CcyPair.parse("EURUSD")));
        assertEquals(2, CcyPair.spotLag(CcyPair.parse("EURCAD")), "only USD/CAD is T+1, crosses are T+2");
    }

    @Test
    void usdLeg() {
        assertTrue(CcyPair.hasUsdLeg(CcyPair.parse("EURUSD")));
        assertTrue(CcyPair.hasUsdLeg(CcyPair.parse("USDJPY")));
        assertFalse(CcyPair.hasUsdLeg(CcyPair.parse("EURGBP")));
    }

    @Test
    void currencyIdsAreIsoNumeric() {
        assertEquals(978, Currencies.fromAlpha("EUR"));
        assertEquals(840, Currencies.fromAlpha("usd"));
        assertEquals("GBP", Currencies.toAlpha(826));
        assertTrue(CcyPair.isValid(CcyPair.parse("GBPUSD")));
        assertFalse(CcyPair.isValid(0));
    }
}
