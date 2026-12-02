package com.turing.md.transport.idle;

/** What a polling loop does when there was no work. */
@FunctionalInterface
public interface IdleStrategy {

    /** @param workCount work done in the last iteration; strategies reset their back-off when &gt; 0 */
    void idle(int workCount);

    static IdleStrategy busySpin() {
        return w -> Thread.onSpinWait();
    }

    static IdleStrategy yielding() {
        return w -> {
            if (w == 0) {
                Thread.yield();
            }
        };
    }

    static IdleStrategy backoff() {
        return new BackoffIdleStrategy(100, 10, 1_000, 1_000_000);
    }
}
