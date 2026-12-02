package com.turing.md.common.collections;

import java.util.Arrays;

/**
 * Open addressing {@code long -> V} map with linear probing and backward-shift deletion
 * (no tombstones, so long-running books don't degrade with churn).
 *
 * <p>No boxing, no per-entry objects, no iterator allocation ({@link #forEach} takes a
 * consumer). Not thread safe; everything that uses it is single-writer by design.
 * {@code Long.MIN_VALUE} is reserved as the empty marker.
 */
public final class Long2ObjectHashMap<V> {

    private long[] keys;
    private Object[] values;
    private int mask;
    private int size;
    private int resizeAt;

    public Long2ObjectHashMap() {
        this(16);
    }

    public Long2ObjectHashMap(int expectedSize) {
        allocate(Hashing.capacityFor(expectedSize));
    }

    private void allocate(int capacity) {
        keys = new long[capacity];
        Arrays.fill(keys, Hashing.EMPTY_KEY);
        values = new Object[capacity];
        mask = capacity - 1;
        resizeAt = (int) (capacity * Hashing.LOAD_FACTOR);
    }

    @SuppressWarnings("unchecked")
    public V get(long key) {
        int i = Hashing.hash(key, mask);
        long k;
        while ((k = keys[i]) != Hashing.EMPTY_KEY) {
            if (k == key) {
                return (V) values[i];
            }
            i = (i + 1) & mask;
        }
        return null;
    }

    public boolean containsKey(long key) {
        return get(key) != null;
    }

    /** Puts {@code value} (must not be null) and returns the previous value or null. */
    @SuppressWarnings("unchecked")
    public V put(long key, V value) {
        Hashing.checkKey(key);
        if (value == null) {
            throw new NullPointerException("null values not supported, use remove()");
        }
        int i = Hashing.hash(key, mask);
        long k;
        while ((k = keys[i]) != Hashing.EMPTY_KEY) {
            if (k == key) {
                V old = (V) values[i];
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
        return null;
    }

    @SuppressWarnings("unchecked")
    public V remove(long key) {
        int i = Hashing.hash(key, mask);
        long k;
        while ((k = keys[i]) != Hashing.EMPTY_KEY) {
            if (k == key) {
                V old = (V) values[i];
                size--;
                shiftBack(i);
                return old;
            }
            i = (i + 1) & mask;
        }
        return null;
    }

    /** Backward-shift deletion: pull later entries of the same probe chain into the hole. */
    private void shiftBack(int hole) {
        int i = hole;
        while (true) {
            int next = (i + 1) & mask;
            long k = keys[next];
            if (k == Hashing.EMPTY_KEY) {
                break;
            }
            int ideal = Hashing.hash(k, mask);
            // can the entry at 'next' move to 'hole'? only if hole lies cyclically in [ideal, next)
            boolean canMove = hole <= next ? (ideal <= hole || ideal > next) : (ideal <= hole && ideal > next);
            if (canMove) {
                keys[hole] = k;
                values[hole] = values[next];
                hole = next;
            }
            i = next;
        }
        keys[hole] = Hashing.EMPTY_KEY;
        values[hole] = null;
    }

    private void rehash(int newCapacity) {
        long[] oldKeys = keys;
        Object[] oldValues = values;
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

    @SuppressWarnings("unchecked")
    public void forEach(LongObjConsumer<V> consumer) {
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] != Hashing.EMPTY_KEY) {
                consumer.accept(keys[i], (V) values[i]);
            }
        }
    }

    /** Fills {@code out} with the keys (in no particular order) and returns how many were written. */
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
        Arrays.fill(values, null);
        size = 0;
    }

    public int size() {
        return size;
    }

    public boolean isEmpty() {
        return size == 0;
    }

    int capacity() {
        return keys.length;
    }
}
