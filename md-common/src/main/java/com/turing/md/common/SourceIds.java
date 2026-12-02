package com.turing.md.common;

/**
 * A source is "the liquidity behind a venue": the venue itself for anonymous CLOBs, or one LP's
 * stream on a multi-bank platform (360T:BankA and 360T:BankB are different sources).
 *
 * <p>Packed as {@code venueId << 16 | lpSlot}. lpSlot 0 means "the venue itself".
 */
public final class SourceIds {

    public static final int NONE = 0;

    private SourceIds() {
    }

    public static int of(int venueId, int lpSlot) {
        if (venueId <= 0 || venueId > 0x7FFF) {
            throw new IllegalArgumentException("venueId out of range: " + venueId);
        }
        if (lpSlot < 0 || lpSlot > 0xFFFF) {
            throw new IllegalArgumentException("lpSlot out of range: " + lpSlot);
        }
        return (venueId << 16) | lpSlot;
    }

    public static int venueOnly(int venueId) {
        return of(venueId, 0);
    }

    public static int venueId(int sourceId) {
        return sourceId >>> 16;
    }

    public static int lpSlot(int sourceId) {
        return sourceId & 0xFFFF;
    }
}
