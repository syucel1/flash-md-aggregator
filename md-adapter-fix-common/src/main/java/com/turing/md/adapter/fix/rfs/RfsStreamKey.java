package com.turing.md.adapter.fix.rfs;

/**
 * One request-for-stream: a venue symbol, a tenor (our code, "1M") and the amount asked for.
 * Multi-bank platforms price per amount, so a ladder of 1m / 5m / 10m is three streams.
 */
public record RfsStreamKey(String symbol, String tenor, long size) {

    public RfsStreamKey {
        if (size <= 0) {
            throw new IllegalArgumentException("stream size must be > 0: " + size);
        }
    }

    @Override
    public String toString() {
        return symbol + "." + tenor + "@" + size;
    }
}
