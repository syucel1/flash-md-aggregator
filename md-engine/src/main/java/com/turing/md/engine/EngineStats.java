package com.turing.md.engine;

/** Shard counters. Single writer. */
public final class EngineStats {

    long events;
    long updatesPublished;
    long snapshotsPublished;
    long notOurs;
    long unknownSource;
    long ignoredFullAmount;
    long lateSpotEvents;
    long spotRekeys;
    long staleTransitions;
    long expiredInstruments;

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

    public long ignoredFullAmount() {
        return ignoredFullAmount;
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

    @Override
    public String toString() {
        return "events=" + events + " updates=" + updatesPublished + " snapshots=" + snapshotsPublished + " unknownSource=" + unknownSource
                + " ignoredFA=" + ignoredFullAmount + " lateSpot=" + lateSpotEvents + " rekeys=" + spotRekeys + " stale=" + staleTransitions;
    }
}
