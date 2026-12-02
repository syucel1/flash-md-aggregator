package com.turing.md.common.collections;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LongArrayListTest {

    @Test
    void addInsertRemove() {
        LongArrayList l = new LongArrayList(2);
        for (int i = 0; i < 10; i++) {
            l.add(i);
        }
        l.add(0, -1);
        assertEquals(11, l.size());
        assertEquals(-1, l.get(0));
        assertEquals(5, l.removeAt(6));
        assertEquals(4, l.indexOf(3));
        l.set(0, 100);
        l.sort();
        assertArrayEquals(new long[] {0, 1, 2, 3, 4, 6, 7, 8, 9, 100}, l.toArray());
        assertThrows(IndexOutOfBoundsException.class, () -> l.get(10));
    }
}
