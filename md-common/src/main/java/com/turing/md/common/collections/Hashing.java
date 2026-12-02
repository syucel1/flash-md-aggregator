package com.turing.md.common.collections;

/** Shared helpers for the primitive maps. */
final class Hashing {

    static final float LOAD_FACTOR = 0.6f;
    static final long EMPTY_KEY = Long.MIN_VALUE;

    private Hashing() {
    }

    /** Fibonacci hashing; our keys (packed ids, prices, order ids) are far from uniform so mixing matters. */
    static int hash(long key, int mask) {
        long h = key * 0x9E3779B97F4A7C15L;
        return (int) (h ^ (h >>> 32)) & mask;
    }

    static int capacityFor(int expectedSize) {
        int needed = (int) Math.ceil(Math.max(4, expectedSize) / LOAD_FACTOR);
        int cap = Integer.highestOneBit(needed - 1) << 1;
        if (cap < 0) {
            throw new IllegalArgumentException("capacity too large for " + expectedSize);
        }
        return cap;
    }

    static void checkKey(long key) {
        if (key == EMPTY_KEY) {
            throw new IllegalArgumentException("Long.MIN_VALUE is reserved and cannot be used as a key");
        }
    }
}
