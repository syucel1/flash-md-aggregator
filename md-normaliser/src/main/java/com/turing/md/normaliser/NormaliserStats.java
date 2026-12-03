package com.turing.md.normaliser;

/** Counters, read by the metrics exporter. Single writer (normaliser thread), plain longs are fine. */
public final class NormaliserStats {

    long rawEvents;
    long published;
    long adapterGaps;
    long unknownVenue;
    long unknownSource;
    long unknownSymbol;
    long invertedRejected;
    long badEntries;
    long offMarket;
    long valueDateMismatch;
    long ignoredKinds;
    long ladders;
    long tradeDateRolls;

    public long rawEvents() {
        return rawEvents;
    }

    public long published() {
        return published;
    }

    public long adapterGaps() {
        return adapterGaps;
    }

    public long unknownVenue() {
        return unknownVenue;
    }

    public long unknownSource() {
        return unknownSource;
    }

    public long unknownSymbol() {
        return unknownSymbol;
    }

    public long invertedRejected() {
        return invertedRejected;
    }

    public long badEntries() {
        return badEntries;
    }

    public long offMarket() {
        return offMarket;
    }

    public long valueDateMismatch() {
        return valueDateMismatch;
    }

    public long ignoredKinds() {
        return ignoredKinds;
    }

    public long ladders() {
        return ladders;
    }

    public long tradeDateRolls() {
        return tradeDateRolls;
    }

    @Override
    public String toString() {
        return "raw=" + rawEvents + " published=" + published + " adapterGaps=" + adapterGaps + " unknownSource=" + unknownSource
                + " unknownSymbol=" + unknownSymbol + " badEntries=" + badEntries + " offMarket=" + offMarket
                + " vdMismatch=" + valueDateMismatch + " rolls=" + tradeDateRolls;
    }
}
