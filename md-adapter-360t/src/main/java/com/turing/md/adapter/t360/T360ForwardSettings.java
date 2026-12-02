package com.turing.md.adapter.t360;

import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.rfs.RfsQuoteDecoder;
import com.turing.md.adapter.fix.rfs.RfsStreams;

import java.util.Locale;

/**
 * How 360T forwards are requested, from the venue's {@code adapter:} block:
 * <pre>
 *     forwardsVia: RFS          # RFS: QuoteRequest per tenor and amount (default); MD: market data like spot
 *     forwardSizes: 1m, 5m      # amounts to request; default quoteSizes, else 1m
 *     rfsLifetimeMs: 0          # ask streams to live this long (0 = until cancelled)
 *     rfsRenewLeadMs: 5000      # renew that much before the lifetime runs out
 *     rfsSilenceMs: 10000       # no quote for this long: re-request
 *     rfsRetryMs: 1000          # after a reject, doubling up to rfsMaxRetryMs
 *     rfsMaxRetryMs: 60000
 *     pointsUnit: RATE          # forward points as a rate (FIX) or in PIPS
 * </pre>
 * Which of these production needs is part of the 360T certification (OQ-8).
 */
public record T360ForwardSettings(Via via, QuoteSizes sizes, RfsStreams.Timings timings, RfsQuoteDecoder.PointsUnit pointsUnit) {

    public enum Via {
        RFS,
        MD
    }

    private static final long MS = 1_000_000L;

    public static T360ForwardSettings from(VenueConfig c, QuoteSizes quoteSizes) {
        Via via = enumOf(Via.class, c.property("forwardsVia", "RFS"), "forwardsVia");
        QuoteSizes sizes = QuoteSizes.parse(c.property("forwardSizes", ""));
        if (sizes.isEmpty()) {
            sizes = quoteSizes.isEmpty() ? QuoteSizes.parse("1m") : quoteSizes;
        }
        RfsStreams.Timings t = new RfsStreams.Timings(
                c.intProperty("rfsLifetimeMs", 0) * MS,
                c.intProperty("rfsRenewLeadMs", 5_000) * MS,
                c.intProperty("rfsSilenceMs", 10_000) * MS,
                c.intProperty("rfsRetryMs", 1_000) * MS,
                c.intProperty("rfsMaxRetryMs", 60_000) * MS);
        RfsQuoteDecoder.PointsUnit unit = enumOf(RfsQuoteDecoder.PointsUnit.class, c.property("pointsUnit", "RATE"), "pointsUnit");
        return new T360ForwardSettings(via, sizes, t, unit);
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String v, String key) {
        try {
            return Enum.valueOf(type, v.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(key + ": unknown value '" + v + "'", e);
        }
    }
}
