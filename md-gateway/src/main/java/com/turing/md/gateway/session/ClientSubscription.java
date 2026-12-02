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
    private final String tenor;
    private final boolean views;
    private long lastInstrument;
    private long lastViewSeq = -1;
    private long lastViewsNanos = Long.MIN_VALUE / 2;
    private long lastVersion = -1;
    private long lastSentNanos = Long.MIN_VALUE / 2;
    private long sent;
    private long deferedForBackpressure;

    public ClientSubscription(int ccyPair, FilterProfile profile, int depth, boolean composition, long throttleNanos) {
        this(ccyPair, "SP", profile, depth, composition, throttleNanos, false);
    }

    /**
     * @param tenor canonical tenor code, "SP" for spot
     * @param views also send the engine's price-for-size views of the instrument
     */
    public ClientSubscription(int ccyPair, String tenor, FilterProfile profile, int depth, boolean composition,
                              long throttleNanos, boolean views) {
        this.ccyPair = ccyPair;
        this.tenor = tenor;
        this.views = views;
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

    /** "EURUSD" for spot, "EURUSD.1M" for a forward: one subscription per key per session. */
    public String key() {
        return key(ccyPair, tenor);
    }

    public static String key(int ccyPair, String tenor) {
        return "SP".equals(tenor) ? CcyPair.toString(ccyPair) : CcyPair.toString(ccyPair) + "." + tenor;
    }

    public String tenor() {
        return tenor;
    }

    public boolean isSpot() {
        return "SP".equals(tenor);
    }

    public boolean views() {
        return views;
    }

    /**
     * Views go out when the engine publishes new ones, throttled like the book but on their own
     * clock: they trail the book they're built from by a message, and waiting for the next book
     * change would leave a quiet pair with stale bands.
     */
    public boolean viewsDue(long viewSeq, long now) {
        return views && viewSeq != lastViewSeq && now - lastViewsNanos >= throttleNanos;
    }

    public void markViewsSent(long viewSeq, long now) {
        lastViewSeq = viewSeq;
        lastViewsNanos = now;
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
        if (instrument != lastInstrument) {
            lastViewSeq = -1; // rolled to a new date: the old views are for another book
        }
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
