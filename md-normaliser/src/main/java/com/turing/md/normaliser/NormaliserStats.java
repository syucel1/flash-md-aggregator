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
    long forwardLadders;
    long pointsConverted;
    long pointsWithoutSpot;
    long indicativeForwards;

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

    public long forwardLadders() {
        return forwardLadders;
    }

    /** Points-only ladders turned into outrights with the venue's own spot. */
    public long pointsConverted() {
        return pointsConverted;
    }

    /** Points-only ladders dropped: the venue never showed us a spot for the pair. */
    public long pointsWithoutSpot() {
        return pointsWithoutSpot;
    }

    /** Forward ladders flagged indicative (built from an old venue spot). */
    public long indicativeForwards() {
        return indicativeForwards;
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
