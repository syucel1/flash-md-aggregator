package com.turing.md.common.collections;

import com.turing.md.testsupport.AllocationGate;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Long2ObjectHashMapTest {

    @Test
    void basicOps() {
        Long2ObjectHashMap<String> m = new Long2ObjectHashMap<>(4);
        assertNull(m.put(1, "a"));
        assertNull(m.put(-5, "b"));
        assertEquals("a", m.put(1, "c"));
        assertEquals("c", m.get(1));
        assertEquals(2, m.size());
        assertEquals("b", m.remove(-5));
        assertNull(m.get(-5));
        assertEquals(1, m.size());
        assertThrows(IllegalArgumentException.class, () -> m.put(Long.MIN_VALUE, "x"));
    }

    @Test
    void behavesLikeHashMapUnderRandomChurn() {
        // small key range => lots of collisions and long probe chains, which is what we want to test
        Random rnd = new Random(1234);
        Long2ObjectHashMap<Long> m = new Long2ObjectHashMap<>(4);
        Map<Long, Long> ref = new HashMap<>();
        for (int i = 0; i < 300_000; i++) {
            long k = rnd.nextInt(2_000) - 1_000;
            int op = rnd.nextInt(10);
            if (op < 5) {
                long v = rnd.nextLong();
                assertEquals(ref.put(k, v), m.put(k, v));
            } else if (op < 8) {
                assertEquals(ref.remove(k), m.remove(k));
            } else {
                assertEquals(ref.get(k), m.get(k));
            }
            assertEquals(ref.size(), m.size());
        }
        int[] seen = {0};
        m.forEach((k, v) -> {
            assertEquals(ref.get(k), v);
            seen[0]++;
        });
        assertEquals(ref.size(), seen[0]);
    }

    @Test
    void growsAndKeepsEverything() {
        Long2ObjectHashMap<Integer> m = new Long2ObjectHashMap<>(2);
        for (int i = 0; i < 10_000; i++) {
            m.put(i * 31L, i);
        }
        for (int i = 0; i < 10_000; i++) {
            assertEquals(Integer.valueOf(i), m.get(i * 31L));
        }
        assertTrue(m.capacity() >= 10_000);
        long[] keys = new long[m.size()];
        assertEquals(10_000, m.keys(keys));
    }

    @Test
    void getAndReplaceDoNotAllocate() {
        Long2ObjectHashMap<String> m = new Long2ObjectHashMap<>(64);
        for (int i = 0; i < 32; i++) {
            m.put(i, "v" + i);
        }
        String v = "replacement";
        long[] i = {0};
        AllocationGate.assertAllocationFree("get/put existing", () -> {
            long k = i[0]++ & 31;
            m.get(k);
            m.put(k, v);
        });
    }
}
