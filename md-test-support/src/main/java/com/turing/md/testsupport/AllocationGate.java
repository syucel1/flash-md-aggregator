package com.turing.md.testsupport;

import java.lang.management.ManagementFactory;

/**
 * Cheap "did this allocate?" check for hot path code, usable from plain unit tests.
 *
 * <p>Uses the per-thread allocation counter exposed by HotSpot. It is not a substitute
 * for JMH + -prof gc, but it runs in CI on every build and catches the common regressions
 * (boxing, lambdas capturing state, accidental String building, iterator allocation).
 *
 * <p>Typical use:
 * <pre>{@code
 *   AllocationGate.assertAllocationFree("book.apply", () -> book.apply(delta));
 * }</pre>
 */
public final class AllocationGate {

    /** Small slack for the odd JIT / class-init allocation that is not ours. */
    public static final long DEFAULT_TOLERANCE_BYTES = 256;
    public static final int DEFAULT_WARMUP = 20_000;
    public static final int DEFAULT_ITERATIONS = 100_000;
    private static final int ROUNDS = 3;

    private static final com.sun.management.ThreadMXBean THREADS =
            (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    static {
        if (THREADS.isThreadAllocatedMemorySupported() && !THREADS.isThreadAllocatedMemoryEnabled()) {
            THREADS.setThreadAllocatedMemoryEnabled(true);
        }
    }

    private AllocationGate() {
    }

    public static boolean isSupported() {
        return THREADS.isThreadAllocatedMemorySupported() && THREADS.isThreadAllocatedMemoryEnabled();
    }

    /**
     * Runs {@code op} {@code warmup} times, then {@code iterations} times while measuring, and
     * returns the bytes allocated by the current thread during the measured loop.
     */
    public static long measure(int warmup, int iterations, Runnable op) {
        for (int i = 0; i < warmup; i++) {
            op.run();
        }
        long before = THREADS.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < iterations; i++) {
            op.run();
        }
        return THREADS.getCurrentThreadAllocatedBytes() - before;
    }

    public static void assertAllocationFree(String what, Runnable op) {
        assertAllocationFree(what, DEFAULT_WARMUP, DEFAULT_ITERATIONS, DEFAULT_TOLERANCE_BYTES, op);
    }

    public static void assertAllocationFree(String what, int warmup, int iterations, long toleranceBytes, Runnable op) {
        if (!isSupported()) {
            // e.g. a JVM without the counter; we'd rather skip than fail spuriously
            return;
        }
        // best of a few rounds: a JIT recompilation or a class load landing inside one round allocates
        // a few hundred bytes that aren't ours. Real per-op garbage shows up in every round.
        long best = Long.MAX_VALUE;
        for (int round = 0; round < ROUNDS && best > toleranceBytes; round++) {
            best = Math.min(best, measure(round == 0 ? warmup : 0, iterations, op));
        }
        if (best > toleranceBytes) {
            throw new AssertionError(String.format(
                    "%s allocated %,d bytes over %,d iterations (~%.1f bytes/op), tolerance %,d bytes",
                    what, best, iterations, (double) best / iterations, toleranceBytes));
        }
    }
}
