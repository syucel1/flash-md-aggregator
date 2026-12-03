package com.turing.md.gateway.session;

import com.turing.md.gateway.auth.Entitlements;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Per connection state: who it is (once authenticated) and what it watches. Gateway thread only. */
public final class ClientSession {

    /** Upper bound on pairs one browser tab may watch; a ladder UI shows a handful. */
    public static final int MAX_SUBSCRIPTIONS = 64;

    private final long connectionId;
    private final long openedNanos;
    private Entitlements entitlements;
    private final Map<Integer, ClientSubscription> subs = new LinkedHashMap<>();
    private long messagesIn;
    private long errors;

    public ClientSession(long connectionId, long openedNanos) {
        this.connectionId = connectionId;
        this.openedNanos = openedNanos;
    }

    public long connectionId() {
        return connectionId;
    }

    public long openedNanos() {
        return openedNanos;
    }

    public boolean isAuthenticated() {
        return entitlements != null;
    }

    public Entitlements entitlements() {
        return entitlements;
    }

    public void authenticated(Entitlements e) {
        this.entitlements = e;
    }

    /** Replaces an existing subscription to the same pair. False if the limit is reached. */
    public boolean subscribe(ClientSubscription s) {
        if (!subs.containsKey(s.ccyPair()) && subs.size() >= MAX_SUBSCRIPTIONS) {
            return false;
        }
        subs.put(s.ccyPair(), s);
        return true;
    }

    public boolean unsubscribe(int ccyPair) {
        return subs.remove(ccyPair) != null;
    }

    public Collection<ClientSubscription> subscriptions() {
        return Collections.unmodifiableCollection(subs.values());
    }

    public void countIn() {
        messagesIn++;
    }

    public void countError() {
        errors++;
    }

    public long messagesIn() {
        return messagesIn;
    }

    public long errors() {
        return errors;
    }
}
