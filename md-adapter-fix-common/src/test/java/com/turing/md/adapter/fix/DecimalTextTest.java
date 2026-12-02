package com.turing.md.adapter.fix;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class DecimalTextTest {

    private final DecimalText d = new DecimalText();

    @Test
    void keepsWhatTheVenueSent() {
        d.parse("1.05312");
        assertEquals(105312, d.mantissa());
        assertEquals(-5, d.exponent());
        d.parse("2000000");
        assertEquals(2_000_000, d.mantissa());
        assertEquals(0, d.exponent());
        d.parse("1.50");
        assertEquals(150, d.mantissa());
        assertEquals(-2, d.exponent());
        d.parse("-0.45");
        assertEquals(-45, d.mantissa());
        assertEquals(-2, d.exponent());
    }

    @Test
    void rejectsJunk() {
        assertThrows(NumberFormatException.class, () -> d.parse(""));
        assertThrows(NumberFormatException.class, () -> d.parse("1.2.3"));
        assertThrows(NumberFormatException.class, () -> d.parse("1e3"));
    }
}
