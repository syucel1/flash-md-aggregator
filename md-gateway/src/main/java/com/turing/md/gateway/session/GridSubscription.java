package com.turing.md.gateway.session;

import com.turing.md.common.CcyPair;
import com.turing.md.schema.aggregated.FilterProfile;

/**
 * A forwards grid a client watches. The grid changes whenever any of its books does, which for a
 * busy pair is all the time, so it has its own (slower) throttle and goes out only when the
 * fingerprint of its inputs moved.
 */
public final class GridSubscription {

    private final int ccyPair;
    private final FilterProfile profile;
    private final long throttleNanos;
    private long lastFingerprint;
    private long lastSentNanos = Long.MIN_VALUE / 2;
    private long sent;

    public GridSubscription(int ccyPair, FilterProfile profile, long throttleNanos) {
        this.ccyPair = ccyPair;
        this.profile = profile;
        this.throttleNanos = throttleNanos;
    }

    public int ccyPair() {
        return ccyPair;
    }

    public String pairName() {
        return CcyPair.toString(ccyPair);
    }

    public FilterProfile profile() {
        return profile;
    }

    public long throttleNanos() {
        return throttleNanos;
    }

    public boolean isDue(long fingerprint, long now) {
        return (sent == 0 || fingerprint != lastFingerprint) && now - lastSentNanos >= throttleNanos;
    }

    public void markSent(long fingerprint, long now) {
        lastFingerprint = fingerprint;
        lastSentNanos = now;
        sent++;
    }

    public long sent() {
        return sent;
    }
}
