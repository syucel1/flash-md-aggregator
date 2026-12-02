package com.turing.md.normaliser;

import com.turing.md.common.PriceScale;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.TradeDateClock;

import java.util.HashMap;
import java.util.Map;

/**
 * Everything the normaliser needs to interpret raw events. Built once at start-up from config
 * files (phase 1 adds the YAML loader); tests build it in code.
 */
public final class NormaliserConfig {

    private final SourceRegistry sources;
    private final HolidayCalendars calendars;
    private final TradeDateClock tradeDateClock;
    private final Map<Integer, VenueRules> venues = new HashMap<>();
    private final Map<Integer, Integer> priceScaleOverrides = new HashMap<>();
    private long heartbeatIntervalNanos = 100_000_000L;
    private int offMarketBps = 100;
    private long spotRefMaxAgeNanos = 2_000_000_000L;

    public NormaliserConfig(SourceRegistry sources, HolidayCalendars calendars, TradeDateClock tradeDateClock) {
        this.sources = sources;
        this.calendars = calendars;
        this.tradeDateClock = tradeDateClock;
    }

    public NormaliserConfig venue(VenueRules rules) {
        venues.put(rules.venueId(), rules);
        return this;
    }

    public NormaliserConfig priceScale(int ccyPair, int scale) {
        if (scale < 0 || scale > PriceScale.MAX) {
            throw new IllegalArgumentException("scale out of range: " + scale);
        }
        priceScaleOverrides.put(ccyPair, scale);
        return this;
    }

    public NormaliserConfig heartbeatIntervalMillis(long ms) {
        this.heartbeatIntervalNanos = ms * 1_000_000L;
        return this;
    }

    /** Prices further than this from the reference mid (in basis points) are counted as off-market. */
    public NormaliserConfig offMarketBps(int bps) {
        this.offMarketBps = bps;
        return this;
    }

    /**
     * A venue spot older than this still converts its points-only forwards, but the result is
     * flagged INDICATIVE (design doc 01 §5).
     */
    public NormaliserConfig spotRefMaxAgeMillis(long ms) {
        if (ms <= 0) {
            throw new IllegalArgumentException("spotRefMaxAgeMs must be > 0");
        }
        this.spotRefMaxAgeNanos = ms * 1_000_000L;
        return this;
    }

    public long spotRefMaxAgeNanos() {
        return spotRefMaxAgeNanos;
    }

    public SourceRegistry sources() {
        return sources;
    }

    public HolidayCalendars calendars() {
        return calendars;
    }

    public TradeDateClock tradeDateClock() {
        return tradeDateClock;
    }

    public VenueRules venue(int venueId) {
        return venues.get(venueId);
    }

    public int priceScale(int ccyPair) {
        Integer s = priceScaleOverrides.get(ccyPair);
        return s != null ? s : PriceScale.defaultFor(ccyPair);
    }

    public long heartbeatIntervalNanos() {
        return heartbeatIntervalNanos;
    }

    public int offMarketBps() {
        return offMarketBps;
    }
}
