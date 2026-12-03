package com.turing.md.common.calendar;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TenorCodesTest {

    @Test
    void ourOwnFormAndFixTenorForm() {
        assertEquals(Tenor.parse("1M"), TenorCodes.parse("1M"));
        assertEquals(Tenor.parse("1M"), TenorCodes.parse("M1"));
        assertEquals(Tenor.parse("2W"), TenorCodes.parse("w2"));
        assertEquals(Tenor.parse("10D"), TenorCodes.parse("D10"));
        assertEquals(Tenor.parse("1Y"), TenorCodes.parse(" Y1 "));
    }

    @Test
    void fixSettlTypeCodes() {
        assertEquals(Tenor.SPOT, TenorCodes.parse("0"));
        assertEquals(Tenor.SPOT, TenorCodes.parse(""));
        assertEquals(Tenor.ON, TenorCodes.parse("1"));
        assertEquals(Tenor.TN, TenorCodes.parse("2"));
        assertEquals(Tenor.SN, TenorCodes.parse("C"));
        assertEquals(Tenor.BROKEN, TenorCodes.parse("6"));
        assertEquals(Tenor.BROKEN, TenorCodes.parse("B"));
    }

    @Test
    void venueAliases() {
        Map<String, String> aliases = Map.of("1MO", "1M", "SPOTNEXT", "SN");
        assertEquals(Tenor.parse("1M"), TenorCodes.parse("1mo", aliases));
        assertEquals(Tenor.SN, TenorCodes.parse("SpotNext", aliases));
        assertThrows(IllegalArgumentException.class, () -> TenorCodes.parse("1MO"));
    }

    @Test
    void rubbish() {
        for (String s : new String[] {"M", "MX", "M0", "3", "XYZ", "1Q"}) {
            assertThrows(IllegalArgumentException.class, () -> TenorCodes.parse(s), s);
        }
    }

    @Test
    void backToFix() {
        assertEquals("M1", TenorCodes.toFixSettlType(Tenor.parse("1M")));
        assertEquals("W2", TenorCodes.toFixSettlType(Tenor.parse("2W")));
        assertEquals("Y1", TenorCodes.toFixSettlType(Tenor.parse("1Y")));
        assertEquals("0", TenorCodes.toFixSettlType(Tenor.SPOT));
        assertEquals("C", TenorCodes.toFixSettlType(Tenor.SN));
        for (String t : new String[] {"ON", "TN", "SN", "3D", "1W", "6M", "2Y"}) {
            Tenor tenor = Tenor.parse(t);
            assertEquals(tenor, TenorCodes.parse(TenorCodes.toFixSettlType(tenor)), "round trip " + t);
        }
    }
}
