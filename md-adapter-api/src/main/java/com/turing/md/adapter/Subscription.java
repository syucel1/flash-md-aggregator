package com.turing.md.adapter;

import com.turing.md.common.CcyPair;

/** One thing we want market data for: a pair and a tenor code ("SP" for spot). */
public record Subscription(int ccyPair, String tenor) {

    public Subscription {
        if (!CcyPair.isValid(ccyPair)) {
            throw new IllegalArgumentException("invalid pair " + ccyPair);
        }
        tenor = tenor == null || tenor.isBlank() ? "SP" : tenor.toUpperCase();
    }

    public static Subscription spot(String pair) {
        return new Subscription(CcyPair.parse(pair), "SP");
    }

    public boolean isSpot() {
        return "SP".equals(tenor);
    }

    @Override
    public String toString() {
        return CcyPair.toString(ccyPair) + "." + tenor;
    }
}
