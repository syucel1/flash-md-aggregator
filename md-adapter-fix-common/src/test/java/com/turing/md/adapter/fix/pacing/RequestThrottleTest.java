package com.turing.md.adapter.fix.pacing;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestThrottleTest {

    private static final long MS = 1_000_000L;

    @Test
    void burstThenSustainedRate() {
        RequestThrottle t = new RequestThrottle(10, 3, 0);
        assertTrue(t.tryAcquire(0));
        assertTrue(t.tryAcquire(0));
        assertTrue(t.tryAcquire(0));
        assertFalse(t.tryAcquire(0), "burst used up");
        assertEquals(100 * MS, t.nanosUntilNext(0));
        assertFalse(t.tryAcquire(99 * MS));
        assertTrue(t.tryAcquire(100 * MS));
        assertFalse(t.tryAcquire(100 * MS));
    }

    @Test
    void bucketNeverOverfills() {
        RequestThrottle t = new RequestThrottle(10, 2, 0);
        assertEquals(2.0, t.available(60_000 * MS), 1e-9);
        assertTrue(t.tryAcquire(60_000 * MS));
        assertTrue(t.tryAcquire(60_000 * MS));
        assertFalse(t.tryAcquire(60_000 * MS));
    }

    @Test
    void clockGoingBackwardsDoesNotMintTokens() {
        RequestThrottle t = new RequestThrottle(1, 1, 1_000 * MS);
        assertTrue(t.tryAcquire(1_000 * MS));
        assertFalse(t.tryAcquire(0));
        assertFalse(t.tryAcquire(1_500 * MS));
        assertTrue(t.tryAcquire(2_000 * MS));
    }

    @Test
    void rejectsNonsense() {
        assertThrows(IllegalArgumentException.class, () -> new RequestThrottle(0, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> new RequestThrottle(5, 0, 0));
    }
}
