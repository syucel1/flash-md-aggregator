package com.turing.md.adapter.lseg;

import com.turing.md.adapter.VenueConfig;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * LSEG Matching dialect switches, read from the venue's {@code adapter:} block. Everything has a
 * default that matches the conformance environment; the venue specific tags (and which of these
 * switches production actually needs) get confirmed during certification - design OQ-8.
 *
 * <pre>
 *   adapter:
 *     type: lseg
 *     bookType: MBP            # MBP (aggregated by price) or MBO (order by order, 278 ids)
 *     marketDepth: 0           # 0 = full book
 *     recovery: SNAPSHOT       # SNAPSHOT (35=V 263=0) or RESUBSCRIBE (unsubscribe + subscribe)
 *     requestsPerSecond: 20
 *     requestBurst: 10
 *     silenceMs: 5000          # per symbol
 *     silenceMs.USDTRY: 30000  # thin pairs
 *     venueSilenceMs: 3000
 *     resetSeqNumOnLogon: true
 *     username: TURINGMD01
 *     passwordRef: env:LSEG_FIX_PASSWORD
 * </pre>
 */
public record LsegSettings(BookType bookType, int marketDepth, Recovery recovery, double requestsPerSecond,
                           int requestBurst, long silenceNanos, Map<String, Long> silenceOverridesNanos,
                           long venueSilenceNanos, boolean resetSeqNumOnLogon, int pacerCapacity) {

    public enum BookType {
        /** market by price: one entry per level, sizes aggregated by the venue */
        MBP,
        /** market by order: one entry per resting order with MDEntryID */
        MBO
    }

    public enum Recovery {
        /** 35=V with SubscriptionRequestType=0: one-off snapshot, the stream stays up */
        SNAPSHOT,
        /** tear the stream down and subscribe again; slower, but works on any FIX 4.4 venue */
        RESUBSCRIBE
    }

    private static final String SILENCE_PREFIX = "silenceMs.";

    public LsegSettings {
        if (marketDepth < 0) {
            throw new IllegalArgumentException("marketDepth must be >= 0");
        }
        if (silenceNanos <= 0 || venueSilenceNanos <= 0) {
            throw new IllegalArgumentException("silence thresholds must be > 0");
        }
        silenceOverridesNanos = Map.copyOf(silenceOverridesNanos);
    }

    public static LsegSettings from(VenueConfig config) {
        Map<String, Long> overrides = new HashMap<>();
        for (Map.Entry<String, String> e : config.properties().entrySet()) {
            if (e.getKey().startsWith(SILENCE_PREFIX)) {
                String symbol = e.getKey().substring(SILENCE_PREFIX.length());
                overrides.put(symbol, millis(e.getValue(), e.getKey()));
            }
        }
        return new LsegSettings(
                enumOf(BookType.class, config.property("bookType", "MBP")),
                config.intProperty("marketDepth", 0),
                enumOf(Recovery.class, config.property("recovery", "SNAPSHOT")),
                Double.parseDouble(config.property("requestsPerSecond", "20")),
                config.intProperty("requestBurst", 10),
                millis(config.property("silenceMs", "5000"), "silenceMs"),
                overrides,
                millis(config.property("venueSilenceMs", "3000"), "venueSilenceMs"),
                config.boolProperty("resetSeqNumOnLogon", true),
                config.intProperty("pacerCapacity", 1024));
    }

    /** Venue symbols are in SLASH form in config overrides ("USD/TRY") or plain ("USDTRY"); we key by plain. */
    public long silenceFor(String venueSymbol) {
        Long v = silenceOverridesNanos.get(venueSymbol.replace("/", ""));
        return v == null ? silenceNanos : v;
    }

    private static long millis(String v, String key) {
        try {
            long ms = Long.parseLong(v.trim());
            if (ms <= 0) {
                throw new IllegalArgumentException(key + " must be > 0, got " + v);
            }
            return ms * 1_000_000L;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + ": not a number of millis: " + v, e);
        }
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String v) {
        try {
            return Enum.valueOf(type, v.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("unknown " + type.getSimpleName() + " '" + v + "'", e);
        }
    }
}
