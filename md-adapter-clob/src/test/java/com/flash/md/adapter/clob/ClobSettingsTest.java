package com.flash.md.adapter.clob;

import com.flash.md.adapter.VenueConfig;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClobSettingsTest {

    private static VenueConfig venue(Map<String, String> props) {
        return new VenueConfig(1, "CLOB", "localhost", 4501, "FLASHMD", "CLOBVENUE", 30, props);
    }

    @Test
    void defaults() {
        ClobSettings s = ClobSettings.from(venue(Map.of()));
        assertEquals(ClobSettings.BookType.MBP, s.bookType());
        assertEquals(ClobSettings.Recovery.SNAPSHOT, s.recovery());
        assertEquals(0, s.marketDepth());
        assertEquals(5_000_000_000L, s.silenceNanos());
    }

    @Test
    void overridesIncludingPerSymbolSilence() {
        ClobSettings s = ClobSettings.from(venue(Map.of("bookType", "mbo", "recovery", "resubscribe", "marketDepth", "10",
                "silenceMs", "2000", "silenceMs.USDTRY", "30000")));
        assertEquals(ClobSettings.BookType.MBO, s.bookType());
        assertEquals(ClobSettings.Recovery.RESUBSCRIBE, s.recovery());
        assertEquals(10, s.marketDepth());
        assertEquals(30_000_000_000L, s.silenceFor("USD/TRY"));
        assertEquals(30_000_000_000L, s.silenceFor("USDTRY"));
        assertEquals(2_000_000_000L, s.silenceFor("EUR/USD"));
    }

    @Test
    void badValuesAreReportedWithTheKey() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ClobSettings.from(venue(Map.of("silenceMs", "soon"))));
        assertTrue(e.getMessage().contains("silenceMs"));
        assertThrows(IllegalArgumentException.class, () -> ClobSettings.from(venue(Map.of("bookType", "L3"))));
        assertThrows(IllegalArgumentException.class, () -> ClobSettings.from(venue(Map.of("venueSilenceMs", "0"))));
        assertThrows(IllegalArgumentException.class, () -> ClobSettings.from(venue(Map.of("marketDepth", "-1"))));
    }
}
