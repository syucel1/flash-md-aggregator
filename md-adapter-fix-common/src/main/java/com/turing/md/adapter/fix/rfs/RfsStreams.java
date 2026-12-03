package com.turing.md.adapter.fix.rfs;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lifecycle of request-for-stream subscriptions (design doc 02 §4.3): which streams we want, which
 * request id each one currently runs under, and when something has to be (re)sent:
 * <ul>
 *   <li>new desired stream -&gt; request</li>
 *   <li>stream with a lifetime -&gt; renew {@code renewLeadNanos} before it runs out</li>
 *   <li>rejected or silent past {@code silenceNanos} -&gt; retry after a backoff (doubling, capped)</li>
 *   <li>trade date roll -&gt; cancel and re-request everything (tenor dates moved)</li>
 *   <li>no longer desired -&gt; cancel</li>
 * </ul>
 * It never sends anything itself: {@link #due} returns actions, the adapter turns them into FIX.
 * Pure and clock-free (time is passed in), so the whole state machine is unit tested.
 */
public final class RfsStreams {

    /** What the adapter should do. */
    public sealed interface Action permits Request, Cancel {
    }

    /** Send a new QuoteRequest with this id. */
    public record Request(RfsStreamKey key, String reqId) implements Action {
    }

    /** Cancel the stream running under this id. */
    public record Cancel(RfsStreamKey key, String reqId) implements Action {
    }

    public enum State {
        /** wanted, nothing sent yet (or waiting out a retry backoff) */
        IDLE,
        /** request sent, no quote yet */
        PENDING,
        /** quotes flowing */
        ACTIVE,
        /** venue said no; retry later */
        REJECTED
    }

    /** Timings. */
    public record Timings(long lifetimeNanos, long renewLeadNanos, long silenceNanos, long retryNanos, long maxRetryNanos) {
        public Timings {
            if (retryNanos <= 0 || maxRetryNanos < retryNanos || silenceNanos <= 0) {
                throw new IllegalArgumentException("bad RFS timings");
            }
            if (lifetimeNanos > 0 && renewLeadNanos >= lifetimeNanos) {
                throw new IllegalArgumentException("renew lead must be shorter than the stream lifetime");
            }
        }

        /** No lifetime, 10s silence, retry 1s doubling to 60s. */
        public static Timings defaults() {
            return new Timings(0, 0, 10_000_000_000L, 1_000_000_000L, 60_000_000_000L);
        }
    }

    private static final class Stream {
        final RfsStreamKey key;
        State state = State.IDLE;
        String reqId;
        long requestedNs;
        long lastQuoteNs;
        long nextTryNs;
        long backoffNs;
        int rejects;
        String lastReject = "";

        Stream(RfsStreamKey key) {
            this.key = key;
        }
    }

    private final String prefix;
    private final Timings timings;
    private final Map<RfsStreamKey, Stream> streams = new LinkedHashMap<>();
    private final Map<String, Stream> byReqId = new HashMap<>();
    private final List<Action> pendingCancels = new ArrayList<>();
    private long nextId;
    private long renewals;
    private long retries;

    /**
     * @param prefix request id prefix, e.g. the venue name; ids are prefix-rfs-n
     */
    public RfsStreams(String prefix, Timings timings) {
        this.prefix = prefix;
        this.timings = timings;
    }

    /** Desired streams now. New ones are requested on the next {@link #due}; dropped ones cancelled. */
    public void desired(Set<RfsStreamKey> keys) {
        for (RfsStreamKey k : keys) {
            streams.computeIfAbsent(k, Stream::new);
        }
        for (Stream s : new ArrayList<>(streams.values())) {
            if (!keys.contains(s.key)) {
                streams.remove(s.key);
                if (s.reqId != null) {
                    byReqId.remove(s.reqId);
                    pendingCancels.add(new Cancel(s.key, s.reqId));
                }
            }
        }
    }

    /** Stream for a request id the venue echoed back, null if it's not (or no longer) ours. */
    public RfsStreamKey keyOf(String reqId) {
        Stream s = byReqId.get(reqId);
        return s == null ? null : s.key;
    }

    public void onQuote(String reqId, long now) {
        Stream s = byReqId.get(reqId);
        if (s == null) {
            return;
        }
        s.state = State.ACTIVE;
        s.lastQuoteNs = now;
        s.rejects = 0;
        s.backoffNs = 0;
    }

    public void onReject(String reqId, String reason, long now) {
        Stream s = byReqId.remove(reqId);
        if (s == null) {
            return;
        }
        s.reqId = null;
        s.state = State.REJECTED;
        s.rejects++;
        s.lastReject = reason == null ? "" : reason;
        s.backoffNs = s.backoffNs == 0 ? timings.retryNanos() : Math.min(timings.maxRetryNanos(), s.backoffNs * 2);
        s.nextTryNs = now + s.backoffNs;
    }

    /** Venue cancelled the whole stream (not just one LP's quote): ask again after the retry delay. */
    public void onVenueCancel(String reqId, long now) {
        onReject(reqId, "cancelled by venue", now);
    }

    /** Session down: nothing is running any more, everything is requested again on the next logon. */
    public void onSessionLost() {
        byReqId.clear();
        pendingCancels.clear();
        for (Stream s : streams.values()) {
            s.reqId = null;
            s.state = State.IDLE;
            s.nextTryNs = 0;
        }
    }

    /** Trade date roll: every running stream is cancelled and asked for again. */
    public void onRoll() {
        for (Stream s : streams.values()) {
            if (s.reqId != null) {
                byReqId.remove(s.reqId);
                pendingCancels.add(new Cancel(s.key, s.reqId));
                s.reqId = null;
            }
            s.state = State.IDLE;
            s.nextTryNs = 0;
            s.backoffNs = 0;
        }
    }

    /** Everything that needs sending now, cancels first. Marks requests as sent. */
    public List<Action> due(long now) {
        List<Action> out = new ArrayList<>(pendingCancels);
        pendingCancels.clear();
        for (Stream s : streams.values()) {
            switch (s.state) {
                case IDLE:
                case REJECTED:
                    if (now >= s.nextTryNs) {
                        if (s.state == State.REJECTED) {
                            retries++;
                        }
                        out.add(request(s, now));
                    }
                    break;
                case PENDING:
                    if (now - s.requestedNs >= timings.silenceNanos()) {
                        out.add(new Cancel(s.key, s.reqId));
                        byReqId.remove(s.reqId);
                        retries++;
                        out.add(request(s, now));
                    }
                    break;
                case ACTIVE:
                    boolean renew = timings.lifetimeNanos() > 0
                            && now - s.requestedNs >= timings.lifetimeNanos() - timings.renewLeadNanos();
                    boolean silent = now - s.lastQuoteNs >= timings.silenceNanos();
                    if (renew || silent) {
                        if (renew) {
                            renewals++;
                        } else {
                            retries++;
                        }
                        // new request first, old one cancelled after it: no gap in prices while renewing
                        String old = s.reqId;
                        byReqId.remove(old);
                        out.add(request(s, now));
                        out.add(new Cancel(s.key, old));
                    }
                    break;
                default:
                    break;
            }
        }
        return out;
    }

    private Request request(Stream s, long now) {
        s.reqId = prefix + "-rfs-" + (++nextId);
        s.state = State.PENDING;
        s.requestedNs = now;
        byReqId.put(s.reqId, s);
        return new Request(s.key, s.reqId);
    }

    public State state(RfsStreamKey key) {
        Stream s = streams.get(key);
        return s == null ? null : s.state;
    }

    public String lastReject(RfsStreamKey key) {
        Stream s = streams.get(key);
        return s == null ? null : s.lastReject;
    }

    public int size() {
        return streams.size();
    }

    public int active() {
        int n = 0;
        for (Stream s : streams.values()) {
            if (s.state == State.ACTIVE) {
                n++;
            }
        }
        return n;
    }

    public long renewals() {
        return renewals;
    }

    public long retries() {
        return retries;
    }
}
