package com.turing.md.engine;

/**
 * What happens to outright books at the 17:00 New York trade date roll.
 *
 * <p>Outright books are keyed by value date (design doc 01 §3), but the streams feeding them were
 * subscribed by tenor. After the roll a venue's "1M" stream means a different date: the old book
 * keeps a now-orphaned ladder until it goes stale, which on a trader's screen looks exactly like a
 * live price. Hence CLEAR is the default.
 */
public enum OutrightRoll {
    /** Empty every outright book; streams re-fill the books for the new dates (adapters re-request at the roll). */
    CLEAR,
    /** Only drop books whose value date is now in the past; the rest age out by staleness. */
    EXPIRED_ONLY
}
