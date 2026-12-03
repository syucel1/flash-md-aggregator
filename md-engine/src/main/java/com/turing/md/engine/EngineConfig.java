package com.turing.md.engine;

import com.turing.md.common.time.EpochClock;
import com.turing.md.engine.ranking.DefaultRanking;
import com.turing.md.engine.ranking.RankingPolicy;
import com.turing.md.engine.view.SizeBands;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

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
    private DuplicatePolicy defaultDuplicatePolicy = DuplicatePolicy.MAX;
    private long crossAlertNanos = 500_000_000L;
    private OutrightRoll outrightRoll = OutrightRoll.CLEAR;
    private SizeBands sizeBands = new SizeBands();
    private EngineListener listener = EngineListener.NONE;
    private final Map<Integer, DuplicatePolicy> duplicatePolicies = new HashMap<>();
    private final Map<Integer, Integer> preferredVenue = new HashMap<>();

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

    /** Crossed / locked longer than this raises {@link EngineListener#onCrossedTooLong}. */
    public EngineConfig crossAlertMillis(long ms) {
        this.crossAlertNanos = ms * 1_000_000L;
        return this;
    }

    public EngineConfig outrightRoll(OutrightRoll r) {
        this.outrightRoll = r;
        return this;
    }

    public OutrightRoll outrightRoll() {
        return outrightRoll;
    }

    /** Size bands for the price-for-size views; none = no views published. */
    public EngineConfig sizeBands(SizeBands b) {
        this.sizeBands = b;
        return this;
    }

    public SizeBands sizeBands() {
        return sizeBands;
    }

    public EngineConfig listener(EngineListener l) {
        this.listener = l == null ? EngineListener.NONE : l;
        return this;
    }

    public long crossAlertNanos() {
        return crossAlertNanos;
    }

    public EngineListener listener() {
        return listener;
    }

    /** Policy for LP groups without an explicit one (design doc 03 §6: MAX). */
    public EngineConfig defaultDuplicatePolicy(DuplicatePolicy p) {
        this.defaultDuplicatePolicy = p;
        return this;
    }

    public EngineConfig duplicatePolicy(int lpId, DuplicatePolicy p) {
        duplicatePolicies.put(lpId, p);
        return this;
    }

    /** PREFER policy for {@code lpId}: only its member on {@code venueId} counts. */
    public EngineConfig preferVenue(int lpId, int venueId) {
        duplicatePolicies.put(lpId, DuplicatePolicy.PREFER);
        preferredVenue.put(lpId, venueId);
        return this;
    }

    /** lpId 0 = anonymous, always SUM. */
    public DuplicatePolicy duplicatePolicy(int lpId) {
        if (lpId == 0) {
            return DuplicatePolicy.SUM;
        }
        DuplicatePolicy p = duplicatePolicies.get(lpId);
        return p != null ? p : defaultDuplicatePolicy;
    }

    public int preferredVenue(int lpId) {
        Integer v = preferredVenue.get(lpId);
        return v == null ? 0 : v;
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
