package com.turing.md.common.collections;

import java.util.Arrays;

/**
 * Open addressing {@code long -> long} map. Same design as {@link Long2ObjectHashMap}; a
 * configurable {@code missingValue} is returned for absent keys (and cannot be stored).
 * Used by the books for entryId -&gt; slot lookups.
 */
public final class Long2LongHashMap {

    private final long missingValue;
    private long[] keys;
    private long[] values;
    private int mask;
    private int size;
    private int resizeAt;

    public Long2LongHashMap(int expectedSize, long missingValue) {
        this.missingValue = missingValue;
        allocate(Hashing.capacityFor(expectedSize));
    }

    private void allocate(int capacity) {
        keys = new long[capacity];
        Arrays.fill(keys, Hashing.EMPTY_KEY);
        values = new long[capacity];
        mask = capacity - 1;
        resizeAt = (int) (capacity * Hashing.LOAD_FACTOR);
    }

    public long missingValue() {
        return missingValue;
    }

    public long get(long key) {
        int i = Hashing.hash(key, mask);
        long k;
        while ((k = keys[i]) != Hashing.EMPTY_KEY) {
            if (k == key) {
                return values[i];
            }
            i = (i + 1) & mask;
        }
        return missingValue;
    }

    public boolean containsKey(long key) {
        return get(key) != missingValue;
    }

    public long put(long key, long value) {
        Hashing.checkKey(key);
        if (value == missingValue) {
            throw new IllegalArgumentException("cannot store the missing value " + missingValue);
        }
        int i = Hashing.hash(key, mask);
        long k;
        while ((k = keys[i]) != Hashing.EMPTY_KEY) {
            if (k == key) {
                long old = values[i];
                values[i] = value;
                return old;
            }
            i = (i + 1) & mask;
        }
        keys[i] = key;
        values[i] = value;
        if (++size > resizeAt) {
            rehash(keys.length << 1);
        }
        return missingValue;
    }

    public long remove(long key) {
        int i = Hashing.hash(key, mask);
        long k;
        while ((k = keys[i]) != Hashing.EMPTY_KEY) {
            if (k == key) {
                long old = values[i];
                size--;
                shiftBack(i);
                return old;
            }
            i = (i + 1) & mask;
        }
        return missingValue;
    }

    private void shiftBack(int hole) {
        int i = hole;
        while (true) {
            int next = (i + 1) & mask;
            long k = keys[next];
            if (k == Hashing.EMPTY_KEY) {
                break;
            }
            int ideal = Hashing.hash(k, mask);
            boolean canMove = hole <= next ? (ideal <= hole || ideal > next) : (ideal <= hole && ideal > next);
            if (canMove) {
                keys[hole] = k;
                values[hole] = values[next];
                hole = next;
            }
            i = next;
        }
        keys[hole] = Hashing.EMPTY_KEY;
    }

    private void rehash(int newCapacity) {
        long[] oldKeys = keys;
        long[] oldValues = values;
        allocate(newCapacity);
        for (int j = 0; j < oldKeys.length; j++) {
            long k = oldKeys[j];
            if (k != Hashing.EMPTY_KEY) {
                int i = Hashing.hash(k, mask);
                while (keys[i] != Hashing.EMPTY_KEY) {
                    i = (i + 1) & mask;
                }
                keys[i] = k;
                values[i] = oldValues[j];
            }
        }
    }

    public void forEach(LongLongConsumer consumer) {
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] != Hashing.EMPTY_KEY) {
                consumer.accept(keys[i], values[i]);
            }
        }
    }

    /** Copies the keys into {@code out} (at least {@link #size()} long), returns how many. Order is unspecified. */
    public int keys(long[] out) {
        int n = 0;
        for (long k : keys) {
            if (k != Hashing.EMPTY_KEY) {
                out[n++] = k;
            }
        }
        return n;
    }

    public void clear() {
        Arrays.fill(keys, Hashing.EMPTY_KEY);
        size = 0;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }
}
