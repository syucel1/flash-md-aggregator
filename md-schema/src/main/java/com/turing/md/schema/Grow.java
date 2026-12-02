package com.turing.md.schema;

import java.util.Arrays;

/** Array growth for the repeating groups. Grows only, so steady state is allocation free. */
final class Grow {

    private Grow() {
    }

    static long[] ensure(long[] a, int n) {
        return a.length >= n ? a : Arrays.copyOf(a, Math.max(n, a.length << 1));
    }

    static int[] ensure(int[] a, int n) {
        return a.length >= n ? a : Arrays.copyOf(a, Math.max(n, a.length << 1));
    }

    static byte[] ensure(byte[] a, int n) {
        return a.length >= n ? a : Arrays.copyOf(a, Math.max(n, a.length << 1));
    }

    static void checkCount(int n, int max, String what) {
        if (n < 0 || n > max) {
            throw new IllegalStateException(what + " count out of range: " + n + " (max " + max + ")");
        }
    }
}
