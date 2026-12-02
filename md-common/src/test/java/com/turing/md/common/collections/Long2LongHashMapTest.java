package com.turing.md.common.collections;

import com.turing.md.testsupport.AllocationGate;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Long2LongHashMapTest {

    private static final long MISSING = -1;

    @Test
    void missingValueSemantics() {
        Long2LongHashMap m = new Long2LongHashMap(8, MISSING);
        assertEquals(MISSING, m.get(42));
        assertEquals(MISSING, m.put(42, 7));
        assertEquals(7, m.put(42, 8));
        assertTrue(m.containsKey(42));
        assertEquals(8, m.remove(42));
        assertFalse(m.containsKey(42));
        assertThrows(IllegalArgumentException.class, () -> m.put(1, MISSING));
    }

    @Test
    void randomChurnAgainstHashMap() {
        Random rnd = new Random(99);
        Long2LongHashMap m = new Long2LongHashMap(4, MISSING);
        Map<Long, Long> ref = new HashMap<>();
        for (int i = 0; i < 300_000; i++) {
            long k = rnd.nextInt(3_000) * 1_000_003L; // price-like keys with a big stride
            if (rnd.nextInt(3) == 0) {
                Long old = ref.remove(k);
                assertEquals(old == null ? MISSING : old, m.remove(k));
            } else {
                long v = rnd.nextInt(1 << 20);
                Long old = ref.put(k, v);
                assertEquals(old == null ? MISSING : old, m.put(k, v));
            }
            assertEquals(ref.size(), m.size());
        }
        ref.forEach((k, v) -> assertEquals((long) v, m.get(k)));
    }

    @Test
    void steadyStatePutRemoveIsAllocationFree() {
        Long2LongHashMap m = new Long2LongHashMap(256, MISSING);
        long[] n = {0};
        AllocationGate.assertAllocationFree("put/remove", () -> {
            long k = n[0]++ & 127;
            m.put(k, k + 1);
            if ((k & 1) == 0) {
                m.remove(k);
            }
        });
    }

    @Test
    void keysCopiesEveryLiveKey() {
        Long2LongHashMap m = new Long2LongHashMap(4, -1);
        for (long k = 1; k <= 20; k++) {
            m.put(k * 7, k);
        }
        m.remove(14);
        long[] out = new long[m.size()];
        assertEquals(19, m.keys(out));
        Arrays.sort(out);
        assertEquals(7, out[0]);
        assertEquals(21, out[1]);
    }
}
