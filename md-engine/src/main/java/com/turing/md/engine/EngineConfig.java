package com.turing.md.engine;

import com.turing.md.common.time.EpochClock;
import com.turing.md.engine.ranking.DefaultRanking;
import com.turing.md.engine.ranking.RankingPolicy;

import java.util.Arrays;

/**
 * Per shard settings.
 *
 * <p>{@code wallClock == null} means "event time": tsAgg is the tsNorm of the triggering event.
 * Replays and golden tests run that way so the output is byte-for-byte reproducible; live shards
 * pass the system clock so tsAgg measures the real engine hop.
 */
public final class EngineConfig {

    private final int shardId;
    private int[] pairs = new int[0];
    private int maxDepth = 20;
    private long snapshotIntervalNanos = 1_000_000_000L;
    private RankingPolicy ranking = new DefaultRanking();
    private EpochClock wallClock;

    public EngineConfig(int shardId) {
        this.shardId = shardId;
    }

    /** Pairs this shard owns; empty = all. */
    public EngineConfig pairs(int... ccyPairs) {
        this.pairs = ccyPairs.clone();
        Arrays.sort(this.pairs);
        return this;
    }

    public EngineConfig maxDepth(int d) {
        if (d < 1 || d > 256) {
            throw new IllegalArgumentException("maxDepth 1..256");
        }
        this.maxDepth = d;
        return this;
    }

    public EngineConfig snapshotIntervalMillis(long ms) {
        this.snapshotIntervalNanos = ms * 1_000_000L;
        return this;
    }

    public EngineConfig ranking(RankingPolicy r) {
        this.ranking = r;
        return this;
    }

    public EngineConfig wallClock(EpochClock clock) {
        this.wallClock = clock;
        return this;
    }

    public int shardId() {
        return shardId;
    }

    public boolean owns(int ccyPair) {
        return pairs.length == 0 || Arrays.binarySearch(pairs, ccyPair) >= 0;
    }

    public int maxDepth() {
        return maxDepth;
    }

    public long snapshotIntervalNanos() {
        return snapshotIntervalNanos;
    }

    public RankingPolicy ranking() {
        return ranking;
    }

    public EpochClock wallClock() {
        return wallClock;
    }
}
