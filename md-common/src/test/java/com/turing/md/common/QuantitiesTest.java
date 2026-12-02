package com.turing.md.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QuantitiesTest {

    @Test
    void shortStrings() {
        assertEquals("5m", Quantities.toShortString(5_000_000));
        assertEquals("1.5m", Quantities.toShortString(1_500_000));
        assertEquals("250k", Quantities.toShortString(250_000));
        assertEquals("0", Quantities.toShortString(0));
        assertEquals("1234", Quantities.toShortString(1234));
    }

    @Test
    void parse() {
        assertEquals(5_000_000, Quantities.parse("5m"));
        assertEquals(2_500_000, Quantities.parse("2.5M"));
        assertEquals(500_000, Quantities.parse("500k"));
        assertEquals(1_000_000, Quantities.parse("1_000_000"));
    }
}
