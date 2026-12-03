package com.turing.md.adapter.fix.pacing;

/**
 * Token bucket for outbound application messages. Venues (LSEG, the multi-bank platforms) disconnect sessions
 * that burst market data requests, which is exactly what a reconnect with 60 subscriptions does.
 *
 * <p>Not thread safe; owned by the pacer thread.
 */
public final class RequestThrottle {

    private final double ratePerNano;
    private final double burst;
    private double tokns;
    private long lastRefilNanos;

    /**
     * @param perSecond sustained rate
     * @param burst     bucket size, i.e. how many can go back to back after a quiet period
     */
    public RequestThrottle(double perSecond, int burst, long nowNanos) {
        if (perSecond <= 0 || burst < 1) {
            throw new IllegalArgumentException("rate " + perSecond + "/s burst " + burst);
        }
        this.ratePerNano = perSecond / 1_000_000_000d;
        this.burst = burst;
        this.tokns = burst;
        this.lastRefilNanos = nowNanos;
    }

    private void refill(long now) {
        if (now > lastRefilNanos) {
            tokns = Math.min(burst, tokns + (now - lastRefilNanos) * ratePerNano);
            lastRefilNanos = now;
        }
    }

    /** Takes a token if there is one. */
    public boolean tryAcquire(long now) {
        refill(now);
        if (tokns >= 1d) {
            tokns -= 1d;
            return true;
        }
        return false;
    }

    /** Nanos until the next token, 0 if one is available now. */
    public long nanosUntilNext(long now) {
        refill(now);
        if (tokns >= 1d) {
            return 0;
        }
        return (long) Math.ceil((1d - tokns) / ratePerNano);
    }

    public double available(long now) {
        refill(now);
        return tokns;
    }
}
