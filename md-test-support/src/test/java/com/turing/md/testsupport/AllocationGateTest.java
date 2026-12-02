package com.turing.md.testsupport;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AllocationGateTest {

    private long counter;
    private Object sink;

    @Test
    void primitiveLoopIsAllocationFree() {
        AllocationGate.assertAllocationFree("counter++", () -> counter++);
        assertTrue(counter > 0);
    }

    @Test
    void detectsAllocations() {
        if (!AllocationGate.isSupported()) {
            return;
        }
        assertThrows(AssertionError.class,
                () -> AllocationGate.assertAllocationFree("new byte[64]", 1_000, 10_000, 256, () -> sink = new byte[64]));
    }
}
