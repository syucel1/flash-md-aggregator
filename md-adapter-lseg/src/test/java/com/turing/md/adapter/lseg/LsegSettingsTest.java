package com.turing.md.adapter.lseg;

import com.turing.md.adapter.VenueConfig;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LsegSettingsTest {

    private static VenueConfig venue(Map<String, String> props) {
        return new VenueConfig(1, "LSEG", "localhost", 4501, "TURINGMD", "LSEGMATCH", 30, props);
    }

    @Test
    void defaults() {
        LsegSettings s = LsegSettings.from(venue(Map.of()));
        assertEquals(LsegSettings.BookType.MBP, s.bookType());
        assertEquals(LsegSettings.Recovery.SNAPSHOT, s.recovery());
        assertEquals(0, s.marketDepth());
        assertEquals(5_000_000_000L, s.silenceNanos());
        assertTrue(s.resetSeqNumOnLogon());
    }

    @Test
    void overridesIncludingPerSymbolSilence() {
        LsegSettings s = LsegSettings.from(venue(Map.of("bookType", "mbo", "recovery", "resubscribe", "marketDepth", "10",
                "silenceMs", "2000", "silenceMs.USDTRY", "30000", "resetSeqNumOnLogon", "false")));
        assertEquals(LsegSettings.BookType.MBO, s.bookType());
        assertEquals(LsegSettings.Recovery.RESUBSCRIBE, s.recovery());
        assertEquals(10, s.marketDepth());
        assertEquals(30_000_000_000L, s.silenceFor("USD/TRY"));
        assertEquals(30_000_000_000L, s.silenceFor("USDTRY"));
        assertEquals(2_000_000_000L, s.silenceFor("EUR/USD"));
        assertFalse(s.resetSeqNumOnLogon());
    }

    @Test
    void badValuesAreReportedWithTheKey() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LsegSettings.from(venue(Map.of("silenceMs", "soon"))));
        assertTrue(e.getMessage().contains("silenceMs"));
        assertThrows(IllegalArgumentException.class, () -> LsegSettings.from(venue(Map.of("bookType", "L3"))));
        assertThrows(IllegalArgumentException.class, () -> LsegSettings.from(venue(Map.of("venueSilenceMs", "0"))));
        assertThrows(IllegalArgumentException.class, () -> LsegSettings.from(venue(Map.of("marketDepth", "-1"))));
    }
}
