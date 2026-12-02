package com.turing.md.adapter.t360;

import com.turing.md.adapter.Subscription;
import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.rfs.RfsQuoteDecoder;
import com.turing.md.adapter.fix.rfs.RfsStreamKey;
import com.turing.md.common.CcyPair;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class T360ForwardSettingsTest {

    private static VenueConfig venue(Map<String, String> props) {
        return new VenueConfig(2, "360T", "localhost", 7000, "TURINGMD", "360T", 30, props);
    }

    @Test
    void defaults() {
        T360ForwardSettings f = T360ForwardSettings.from(venue(Map.of()), QuoteSizes.parse(""));
        assertEquals(T360ForwardSettings.Via.RFS, f.via());
        assertEquals("1m", f.sizes().format());
        assertEquals(0, f.timings().lifetimeNanos());
        assertEquals(RfsQuoteDecoder.PointsUnit.RATE, f.pointsUnit());
        assertEquals("1m,5m", T360ForwardSettings.from(venue(Map.of()), QuoteSizes.parse("5m,1m")).sizes().format(),
                "falls back to the spot quote sizes");
    }

    @Test
    void everythingSet() {
        T360ForwardSettings f = T360ForwardSettings.from(venue(Map.of("forwardsVia", "md", "forwardSizes", "2m, 10m",
                "rfsLifetimeMs", "60000", "rfsRenewLeadMs", "5000", "pointsUnit", "pips")), QuoteSizes.parse("1m"));
        assertEquals(T360ForwardSettings.Via.MD, f.via());
        assertEquals("2m,10m", f.sizes().format());
        assertEquals(60_000_000_000L, f.timings().lifetimeNanos());
        assertEquals(RfsQuoteDecoder.PointsUnit.PIPS, f.pointsUnit());
    }

    @Test
    void invalid() {
        assertThrows(IllegalArgumentException.class, () -> T360ForwardSettings.from(venue(Map.of("forwardsVia", "fax")), QuoteSizes.parse("")));
        assertThrows(IllegalArgumentException.class, () -> T360ForwardSettings.from(venue(Map.of("rfsLifetimeMs", "1000",
                "rfsRenewLeadMs", "2000")), QuoteSizes.parse("")));
    }

    @Test
    void streamPlanIsTenorsTimesSizes() {
        Set<RfsStreamKey> plan = ForwardStreamPlan.streams(List.of(Subscription.spot("EURUSD"), Subscription.parse("EURUSD.1M"),
                Subscription.parse("GBPUSD.SN")), QuoteSizes.parse("1m,5m"), p -> CcyPair.toString(p).substring(0, 3) + "/"
                + CcyPair.toString(p).substring(3));
        assertEquals(4, plan.size());
        assertEquals(new RfsStreamKey("EUR/USD", "1M", 1_000_000), plan.iterator().next());
        assertEquals(true, plan.contains(new RfsStreamKey("GBP/USD", "SN", 5_000_000)));
    }
}
