package com.turing.md.gateway.market;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.gateway.json.JsonReader;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.schema.aggregated.FilterProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.turing.md.gateway.market.MarketBooks.EURUSD;
import static com.turing.md.gateway.market.MarketBooks.TS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForwardGridRendererTest {

    private final InstrumentIndex idx = new InstrumentIndex(HolidayCalendars.bundled(), TenorSet.parse("1W,1M,2M,3M,6M"));
    private final AggBookMirror mirror = new AggBookMirror();
    private final ForwardGridRenderer r = new ForwardGridRenderer();
    private int oneM;
    private int threeM;

    private void feed(long key, long bid, long ask) {
        AggBookMirror.Book b = mirror.apply(MarketBooks.book(key, bid, ask));
        idx.onBook(b.instrument(), TS);
    }

    @BeforeEach
    void books() {
        feed(InstrumentKey.spot(EURUSD, 20261204), 1_084_950, 1_085_000);
        oneM = idx.valueDate(EURUSD, TenorCodes.parse("1M"));
        threeM = idx.valueDate(EURUSD, TenorCodes.parse("3M"));
        feed(InstrumentKey.outright(EURUSD, oneM), 1_085_230, 1_085_300);    // +28 / +30 pipettes
        feed(InstrumentKey.outright(EURUSD, threeM), 1_085_850, 1_085_960);  // +90 / +96
        feed(InstrumentKey.outright(EURUSD, 20261223), 1_085_100, 0);         // broken date, bid only
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, Object>> rows(Map<String, Object> grid) {
        Map<String, Map<String, Object>> byTenor = new java.util.LinkedHashMap<>();
        for (Object o : (List<Object>) grid.get("rows")) {
            Map<String, Object> row = (Map<String, Object>) o;
            byTenor.put((String) row.get("tenor"), row);
        }
        return byTenor;
    }

    @SuppressWarnings("unchecked")
    @Test
    void liveRowsInterpolatedRowsAndBrokenDates() {
        Map<String, Object> g = JsonReader.parseObject(r.render(EURUSD, "EURUSD", idx, mirror, FilterProfile.DISPLAY, 6));
        assertEquals("fwdgrid", g.get("type"));
        assertEquals("2026-12-02", g.get("tradeDate"));
        Map<String, Object> spot = (Map<String, Object>) g.get("spot");
        assertEquals("2026-12-04", spot.get("valueDate"));
        assertEquals("1.084950", spot.get("bid"));

        Map<String, Map<String, Object>> rows = rows(g);
        assertEquals(List.of("1W", "2026-12-23", "1M", "2M", "3M", "6M"), List.copyOf(rows.keySet()), "date order");

        Map<String, Object> m1 = rows.get("1M");
        assertEquals(false, m1.get("interp"));
        assertEquals("1.085230", m1.get("bid"));
        assertEquals("+2.8", m1.get("bidPts"));
        assertEquals("+3.0", m1.get("askPts"));
        assertEquals(3L, m1.get("sources"), "one on the bid, two on the ask");

        // 1W sits between spot (0) and 1M: interpolated, priced off spot
        Map<String, Object> w1 = rows.get("1W");
        assertEquals(true, w1.get("interp"));
        assertEquals(0L, w1.get("sources"));
        assertTrue(((String) w1.get("bidPts")).startsWith("+0."), "a fraction of the 1M points: " + w1.get("bidPts"));

        // 2M between 1M and 3M
        Map<String, Object> m2 = rows.get("2M");
        assertEquals(true, m2.get("interp"));
        double pts = Double.parseDouble((String) m2.get("bidPts"));
        assertTrue(pts > 2.8 && pts < 9.0, "between the pillars: " + pts);

        // beyond the last pillar: no extrapolation
        Map<String, Object> m6 = rows.get("6M");
        assertNull(m6.get("bid"));
        assertNull(m6.get("bidPts"));

        // broken date with a bid only
        Map<String, Object> broken = rows.get("2026-12-23");
        assertEquals(false, broken.get("interp"));
        assertEquals("1.085100", broken.get("bid"));
        assertNull(broken.get("ask"));
        assertNull(broken.get("askPts"));
    }

    @Test
    void fingerprintMovesWithAnyBookOfThePair() {
        long f0 = r.fingerprint(EURUSD, idx, mirror);
        assertEquals(f0, r.fingerprint(EURUSD, idx, mirror));
        feed(InstrumentKey.outright(EURUSD, threeM), 1_085_860, 1_085_960);
        long f1 = r.fingerprint(EURUSD, idx, mirror);
        assertNotEquals(f0, f1);
        feed(InstrumentKey.spot(EURUSD, 20261204), 1_084_960, 1_085_000);
        assertNotEquals(f1, r.fingerprint(EURUSD, idx, mirror));
    }

    @SuppressWarnings("unchecked")
    @Test
    void noSpotMeansNoPointsButOutrightsStillShow() {
        InstrumentIndex lonely = new InstrumentIndex(HolidayCalendars.bundled(), TenorSet.parse("1M"));
        AggBookMirror mm = new AggBookMirror();
        mm.apply(MarketBooks.book(InstrumentKey.outright(EURUSD, oneM), 1_085_230, 1_085_300));
        lonely.onBook(InstrumentKey.outright(EURUSD, oneM), TS);
        Map<String, Object> g = JsonReader.parseObject(r.render(EURUSD, "EURUSD", lonely, mm, FilterProfile.DISPLAY, 6));
        Map<String, Object> row = rows(g).get("1M");
        assertEquals("1.085230", row.get("bid"));
        assertNull(row.get("bidPts"));
        assertNull(((Map<String, Object>) g.get("spot")).get("bid"));
    }
}
