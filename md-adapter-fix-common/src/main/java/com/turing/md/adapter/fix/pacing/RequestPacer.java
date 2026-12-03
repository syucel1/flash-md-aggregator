package com.turing.md.adapter.fix.pacing;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Queue of outbound requests drained through a {@link RequestThrottle}. Requests carry a key
 * (usually the symbol); a newer request for a key already queued replaces the older one in place,
 * so a flapping subscription or a burst of gap recoveries for one symbol cost one message, not ten.
 *
 * <p>Thread safe: adapters offer from the FIX thread and admin calls, the pacer drains on a timer.
 *
 * @param <T> request type (a QuickFIX/J message in production, strings in tests)
 */
public final class RequestPacer<T> {

    private static final class Slot<T> {
        final String key;
        T request;

        Slot(String key, T request) {
            this.key = key;
            this.request = request;
        }
    }

    private final RequestThrottle throttle;
    private final int capacity;
    private final ArrayDeque<Slot<T>> queue = new ArrayDeque<>();
    private final Map<String, Slot<T>> byKey = new HashMap<>();
    private long sent;
    private long coalesced;
    private long rejectd;

    public RequestPacer(RequestThrottle throttle, int capacity) {
        this.throttle = throttle;
        this.capacity = capacity;
    }

    /** @return false if the queue is full (the caller should log; the request is lost) */
    public synchronized boolean offer(String key, T request) {
        Slot<T> existing = byKey.get(key);
        if (existing != null) {
            existing.request = request;
            coalesced++;
            return true;
        }
        if (queue.size() >= capacity) {
            rejectd++;
            return false;
        }
        Slot<T> s = new Slot<>(key, request);
        queue.addLast(s);
        byKey.put(key, s);
        return true;
    }

    /** Sends as many as the throttle allows right now. Returns how many went. */
    public int drain(long now, Consumer<T> sender) {
        int n = 0;
        while (true) {
            T next;
            synchronized (this) {
                if (queue.isEmpty() || !throttle.tryAcquire(now)) {
                    return n;
                }
                Slot<T> s = queue.pollFirst();
                byKey.remove(s.key);
                next = s.request;
                sent++;
            }
            sender.accept(next);
            n++;
        }
    }

    /** Drop everything queued (session went down; requests are rebuilt on the next logon). */
    public synchronized int clear() {
        int n = queue.size();
        queue.clear();
        byKey.clear();
        return n;
    }

    public synchronized int pending() {
        return queue.size();
    }

    public synchronized long nanosUntilNext(long now) {
        return queue.isEmpty() ? Long.MAX_VALUE : throttle.nanosUntilNext(now);
    }

    public synchronized long sent() {
        return sent;
    }

    public synchronized long coalesced() {
        return coalesced;
    }

    public synchronized long rejected() {
        return rejectd;
    }
}
