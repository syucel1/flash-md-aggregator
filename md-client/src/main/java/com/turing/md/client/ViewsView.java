package com.turing.md.client;

import com.turing.md.common.Side;
import com.turing.md.schema.aggregated.AggViews;

/**
 * Price-for-size views of one instrument (design doc 03 §4) as the client last received them.
 * Flyweight like {@link AggBookView}: valid during the callback.
 */
public final class ViewsView {

    private AggViews v;

    ViewsView wrap(AggViews views) {
        this.v = views;
        return this;
    }

    private static int s(Side side) {
        return side == Side.BID ? 0 : 1;
    }

    public long instrument() {
        return v.instrument();
    }

    public int bandCount() {
        return v.bandCount();
    }

    public long bandSize(int band) {
        return v.bandSize(band);
    }

    /** Index of the band for exactly this size, -1 if not configured. */
    public int band(long size) {
        for (int b = 0; b < v.bandCount(); b++) {
            if (v.bandSize(b) == size) {
                return b;
            }
        }
        return -1;
    }

    public long sweepVwap(Side side, int band) {
        return v.sweepVwap(band, s(side));
    }

    public long sweepWorst(Side side, int band) {
        return v.sweepWorst(band, s(side));
    }

    public long sweepFilled(Side side, int band) {
        return v.sweepFilled(band, s(side));
    }

    public long fullAmountPrice(Side side, int band) {
        return v.faPrice(band, s(side));
    }

    public int fullAmountSource(Side side, int band) {
        return v.faSource(band, s(side));
    }

    public long fullAmountPrice2(Side side, int band) {
        return v.faPrice2(band, s(side));
    }

    public long combinedVwap(Side side, int band) {
        return v.combinedVwap(band, s(side));
    }

    public long combinedWorst(Side side, int band) {
        return v.combinedWorst(band, s(side));
    }

    public long combinedFilled(Side side, int band) {
        return v.combinedFilled(band, s(side));
    }

    public long tsAgg() {
        return v.tsAgg();
    }
}
