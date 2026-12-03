package com.turing.md.gateway.session;

import com.turing.md.common.CcyPair;
import com.turing.md.schema.aggregated.FilterProfile;

/**
 * One pair a client watches, with how it wants it rendered and how often. Mutable state
 * (last version sent, when) lives here too; owned by the gateway thread.
 */
public final class ClientSubscription {

    private final int ccyPair;
    private final FilterProfile profile;
    private final int depth;
    private final boolean composition;
    private final long throttleNanos;
    private long lastInstrument;
    private long lastVersion = -1;
    private long lastSentNanos = Long.MIN_VALUE / 2;
    private long sent;
    private long deferedForBackpressure;

    public ClientSubscription(int ccyPair, FilterProfile profile, int depth, boolean composition, long throttleNanos) {
        this.ccyPair = ccyPair;
        this.profile = profile;
        this.depth = depth;
        this.composition = composition;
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

    public int depth() {
        return depth;
    }

    public boolean composition() {
        return composition;
    }

    public long throttleNanos() {
        return throttleNanos;
    }

    /** Due if the book changed (or rolled to a new value date) and the throttle interval passed. */
    public boolean isDue(long instrument, long version, long now) {
        if (instrument == lastInstrument && version == lastVersion) {
            return false;
        }
        return now - lastSentNanos >= throttleNanos;
    }

    public void markSent(long instrument, long version, long now) {
        lastInstrument = instrument;
        lastVersion = version;
        lastSentNanos = now;
        sent++;
    }

    public void markDeferred() {
        deferedForBackpressure++;
    }

    public long sent() {
        return sent;
    }

    public long deferred() {
        return deferedForBackpressure;
    }
}
