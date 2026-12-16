package com.flash.md.client;

import java.util.concurrent.locks.LockSupport;

/** What the client's own thread does when there was nothing to read. */
public enum WaitStrategy {
    /** lowest latency, burns a core: production algos on isolated cores */
    BUSY_SPIN {
        @Override
        void idle(int idleRounds) {
            Thread.onSpinWait();
        }
    },
    /** spin a little, then yield */
    YIELDING {
        @Override
        void idle(int idleRounds) {
            if (idleRounds < 100) {
                Thread.onSpinWait();
            } else {
                Thread.yield();
            }
        }
    },
    /** spin, yield, then park up to 1 ms: research and back-testing on shared machines */
    BACKOFF {
        @Override
        void idle(int idleRounds) {
            if (idleRounds < 100) {
                Thread.onSpinWait();
            } else if (idleRounds < 200) {
                Thread.yield();
            } else {
                LockSupport.parkNanos(Math.min(1_000_000L, 1_000L * (idleRounds - 199)));
            }
        }
    };

    abstract void idle(int idleRounds);
}
