package com.turing.md.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InstrumentKeyTest {

    private static final int EURUSD = CcyPair.parse("EURUSD");

    @Test
    void packsAndUnpacks() {
        long key = InstrumentKey.spot(EURUSD, 20261204);
        assertEquals(EURUSD, InstrumentKey.ccyPair(key));
        assertEquals(ProductType.SPOT, InstrumentKey.product(key));
        assertEquals(20261204, InstrumentKey.valueDate(key));
    }

    @Test
    void sameTenorDifferentDateIsADifferentInstrument() {
        long a = InstrumentKey.outright(EURUSD, 20270104);
        long b = InstrumentKey.outright(EURUSD, 20270105);
        assertNotEquals(a, b);
        assertNotEquals(InstrumentKey.spot(EURUSD, 20270104), a);
    }

    @Test
    void stringFormatRoundTrips() {
        long key = InstrumentKey.outright(CcyPair.parse("USDJPY"), 20270304);
        assertEquals("USDJPY.FW.20270304", InstrumentKey.toString(key));
        assertEquals(key, InstrumentKey.parse("USDJPY.FW.20270304"));
    }

    @Test
    void withValueDateKeepsPairAndProduct() {
        long key = InstrumentKey.spot(EURUSD, 20261204);
        long rolled = InstrumentKey.withValueDate(key, 20261207);
        assertEquals(EURUSD, InstrumentKey.ccyPair(rolled));
        assertEquals(ProductType.SPOT, InstrumentKey.product(rolled));
        assertEquals(20261207, InstrumentKey.valueDate(rolled));
    }

    @Test
    void rejectsNonDates() {
        assertThrows(IllegalArgumentException.class, () -> InstrumentKey.spot(EURUSD, 261204));
    }
}
