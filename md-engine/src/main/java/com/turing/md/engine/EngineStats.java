package com.turing.md.engine;

/** Shard counters. Single writer. */
public final class EngineStats {

    long events;
    long updatesPublished;
    long snapshotsPublished;
    long notOurs;
    long unknownSource;
    long ladders;
    long quoteCancels;
    long expiredQuotes;
    long crossedAlerts;
    long lateSpotEvents;
    long spotRekeys;
    long staleTransitions;
    long expiredInstruments;
    long rolledOutrights;
    long viewsPublished;

    public long events() {
        return events;
    }

    public long updatesPublished() {
        return updatesPublished;
    }

    public long snapshotsPublished() {
        return snapshotsPublished;
    }

    public long notOurs() {
        return notOurs;
    }

    public long unknownSource() {
        return unknownSource;
    }

    public long ladders() {
        return ladders;
    }

    public long quoteCancels() {
        return quoteCancels;
    }

    public long expiredQuotes() {
        return expiredQuotes;
    }

    public long crossedAlerts() {
        return crossedAlerts;
    }

    public long lateSpotEvents() {
        return lateSpotEvents;
    }

    public long spotRekeys() {
        return spotRekeys;
    }

    public long staleTransitions() {
        return staleTransitions;
    }

    public long expiredInstruments() {
        return expiredInstruments;
    }

    /** Outright books emptied at a trade date roll (OutrightRoll.CLEAR). */
    public long viewsPublished() {
        return viewsPublished;
    }

    public long rolledOutrights() {
        return rolledOutrights;
    }

    @Override
    public String toString() {
        return "events=" + events + " updates=" + updatesPublished + " snapshots=" + snapshotsPublished + " unknownSource=" + unknownSource
                + " ladders=" + ladders + " lateSpot=" + lateSpotEvents + " rekeys=" + spotRekeys + " stale=" + staleTransitions;
    }
}
