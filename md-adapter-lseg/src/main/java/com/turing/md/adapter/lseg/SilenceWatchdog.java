package com.turing.md.adapter.lseg;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Notices subscribed symbols that stopped ticking. A CLOB book that is quiet for a few seconds
 * in EURUSD is not quiet, it is broken (dropped subscription, stuck gateway), and the cheapest fix
 * is a fresh snapshot. Thin pairs get their own (longer) threshold.
 *
 * <p>Each silence is reported once; the symbol is re-armed by its next update. A venue-wide
 * silence (nothing at all for the venue threshold) is reported separately so the adapter can
 * raise VENUE_SILENT instead of re-requesting every book. Heartbeats don't count: they prove the
 * session, not the data.
 *
 * <p>Not thread safe: updated and checked on the adapter thread.
 */
public final class SilenceWatchdog {

    private static final class Watch {
        final long thresholdNanos;
        long lastUpdateNanos;
        boolean reported;

        Watch(long thresholdNanos, long now) {
            this.thresholdNanos = thresholdNanos;
            this.lastUpdateNanos = now;
        }
    }

    /** Result of one {@link #check}. */
    public record Check(List<String> silentSymbols, boolean venueSilent, long venueQuietNanos) {
        public boolean isEmpty() {
            return silentSymbols.isEmpty() && !venueSilent;
        }
    }

    private final long defaultThresholdNanos;
    private final long venueThresholdNanos;
    private final Map<String, Long> overrides;
    private final Map<String, Watch> watches = new HashMap<>();
    private long lastAnyNanos;
    private boolean venueReported;

    /**
     * @param defaultThresholdNanos silence after which a symbol is suspicious
     * @param venueThresholdNanos   silence across all symbols after which the venue is
     * @param perSymbolNanos        thresholds for specific (thin) symbols
     */
    public SilenceWatchdog(long defaultThresholdNanos, long venueThresholdNanos, Map<String, Long> perSymbolNanos, long now) {
        this.defaultThresholdNanos = defaultThresholdNanos;
        this.venueThresholdNanos = venueThresholdNanos;
        this.overrides = Map.copyOf(perSymbolNanos);
        this.lastAnyNanos = now;
    }

    public void watch(String symbol, long now) {
        watches.computeIfAbsent(symbol, s -> new Watch(overrides.getOrDefault(s, defaultThresholdNanos), now));
    }

    public void unwatch(String symbol) {
        watches.remove(symbol);
    }

    public void onUpdate(String symbol, long now) {
        lastAnyNanos = now;
        venueReported = false;
        Watch w = watches.get(symbol);
        if (w != null) {
            w.lastUpdateNanos = now;
            w.reported = false;
        }
    }

    /** Restart every clock, e.g. after logon (we expect fresh snapshots). */
    public void rearmAll(long now) {
        lastAnyNanos = now;
        venueReported = false;
        for (Watch w : watches.values()) {
            w.lastUpdateNanos = now;
            w.reported = false;
        }
    }

    public Check check(long now) {
        long quiet = now - lastAnyNanos;
        if (!watches.isEmpty() && quiet >= venueThresholdNanos) {
            if (venueReported) {
                return new Check(List.of(), false, quiet);
            }
            venueReported = true;
            for (Watch w : watches.values()) {
                w.reported = true; // venue-wide covers them, don't double report
            }
            return new Check(List.of(), true, quiet);
        }
        List<String> silent = null;
        for (Map.Entry<String, Watch> e : watches.entrySet()) {
            Watch w = e.getValue();
            if (!w.reported && now - w.lastUpdateNanos >= w.thresholdNanos) {
                w.reported = true;
                if (silent == null) {
                    silent = new ArrayList<>();
                }
                silent.add(e.getKey());
            }
        }
        if (silent == null) {
            return new Check(List.of(), false, quiet);
        }
        silent.sort(null);
        return new Check(silent, false, quiet);
    }

    public int watched() {
        return watches.size();
    }
}
