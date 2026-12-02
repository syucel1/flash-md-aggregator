package com.turing.md.adapter;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/** Immutable set of subscriptions plus set arithmetic for incremental (un)subscribe. */
public final class SubscriptionSet {

    private static final SubscriptionSet EMPTY = new SubscriptionSet(Set.of());

    private final Set<Subscription> subs;

    private SubscriptionSet(Set<Subscription> subs) {
        this.subs = subs;
    }

    public static SubscriptionSet of(Set<Subscription> subs) {
        return new SubscriptionSet(Collections.unmodifiableSet(new LinkedHashSet<>(subs)));
    }

    /** Keeps the given order; duplicates (e.g. "1M" and "M1") collapse into one. */
    public static SubscriptionSet of(Subscription... subs) {
        return of(new LinkedHashSet<>(Arrays.asList(subs)));
    }

    public static SubscriptionSet empty() {
        return EMPTY;
    }

    public Set<Subscription> all() {
        return subs;
    }

    public boolean contains(Subscription s) {
        return subs.contains(s);
    }

    /** Subscriptions in this set but not in {@code other}. */
    public Set<Subscription> minus(SubscriptionSet other) {
        Set<Subscription> out = new LinkedHashSet<>(subs);
        out.removeAll(other.subs);
        return out;
    }

    /** Spot subscriptions only. */
    public Set<Subscription> spot() {
        Set<Subscription> out = new LinkedHashSet<>();
        for (Subscription s : all()) {
            if (s.isSpot()) {
                out.add(s);
            }
        }
        return out;
    }

    /** Forward (outright) subscriptions only. */
    public Set<Subscription> forwards() {
        Set<Subscription> out = new LinkedHashSet<>();
        for (Subscription s : all()) {
            if (!s.isSpot()) {
                out.add(s);
            }
        }
        return out;
    }

    public int size() {
        return subs.size();
    }

    @Override
    public String toString() {
        return subs.toString();
    }
}
