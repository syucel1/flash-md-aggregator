package com.turing.md.common.forward;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Prices;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForwardCurveTest {

    private static final int SPOT = 20261204;

    private static ForwardCurve curve() {
        ForwardCurve c = new ForwardCurve(CcyPair.parse("EURUSD"), SPOT);
        c.put(20261203, -40, -35, 1);   // TN, before spot
        c.put(20261211, 280, 300, 1);   // 1W
        c.put(20270104, 1_230, 1_250, 1); // 1M (31 days after spot)
        return c;
    }

    @Test
    void exactPillarsAndSpot() {
        ForwardCurve c = curve();
        assertEquals(new ForwardCurve.Quote(20261211, 280, 300, false), c.quote(20261211));
        ForwardCurve.Quote spot = c.quote(SPOT);
        assertEquals(0, spot.bidPoints());
        assertFalse(spot.interpolated());
        assertEquals(3, c.pillarCount());
    }

    @Test
    void brokenDatesInterpolateIncludingAgainstSpot() {
        ForwardCurve c = curve();
        // 3 days after spot, 7 day gap spot..1W: 280 * 3/7 = 120, 300 * 3/7 = 128.57 -> 129
        ForwardCurve.Quote q = c.quote(20261207);
        assertTrue(q.interpolated());
        assertEquals(120, q.bidPoints());
        assertEquals(129, q.askPoints());
        // halfway-ish between 1W (Dec 11) and 1M (Jan 4): Dec 23 is 12 of 24 days
        ForwardCurve.Quote mid = c.quote(20261223);
        assertEquals(280 + (1_230 - 280) / 2, mid.bidPoints());
        assertEquals(300 + (1_250 - 300) / 2, mid.askPoints());
        assertEquals(mid.midPoints(), (mid.bidPoints() + mid.askPoints()) / 2);
    }

    @Test
    void noExtrapolation() {
        ForwardCurve c = curve();
        assertFalse(c.quote(20270301).isKnown());
        assertFalse(c.quote(20261201).isKnown());
        ForwardCurve onlySpot = new ForwardCurve(CcyPair.parse("EURUSD"), SPOT);
        assertFalse(onlySpot.quote(20261211).isKnown());
    }

    @Test
    void oneSidedPillarsStayOneSided() {
        ForwardCurve c = new ForwardCurve(CcyPair.parse("EURUSD"), SPOT);
        c.put(20261211, 280, Prices.NULL, 1);
        ForwardCurve.Quote q = c.quote(20261207);
        assertEquals(120, q.bidPoints());
        assertEquals(Prices.NULL, q.askPoints());
        assertFalse(q.isKnown());
    }

    @Test
    void outrights() {
        ForwardCurve c = curve();
        assertEquals(1_084_950 + 1_230, c.outrightBid(20270104, 1_084_950));
        assertEquals(1_085_000 + 1_250, c.outrightAsk(20270104, 1_085_000));
        assertEquals(Prices.NULL, c.outrightAsk(20280104, 1_085_000));
    }

    @Test
    void updatesRemovalExpiryAndRoll() {
        ForwardCurve c = curve();
        c.put(20261211, 281, 301, 5);
        assertEquals(281, c.quote(20261211).bidPoints());
        c.put(SPOT, 99, 99, 5);
        assertEquals(0, c.quote(SPOT).bidPoints(), "spot pillar ignored");
        assertEquals(2, c.expire(5), "the two not touched at t=5");
        assertEquals(1, c.pillarCount());
        assertTrue(c.remove(20261211));
        assertFalse(c.remove(20261211));

        ForwardCurve r = curve();
        // roll: trade date Dec 3 -> Dec 4, new spot Dec 7. TN (Dec 3) is gone, old spot isn't a pillar anyway
        r.roll(20261207, 20261204);
        assertEquals(2, r.pillarCount());
        assertEquals(20261211, r.pillarDate(0));
        assertEquals(20261207, r.spotDate());
    }

    @Test
    void manyInsertsOutOfOrderStaySorted() {
        ForwardCurve c = new ForwardCurve(CcyPair.parse("EURUSD"), SPOT);
        int[] ds = {20270604, 20261211, 20270304, 20261218, 20270104, 20271206, 20270204, 20261207, 20270905,
            20261225, 20270404, 20270504, 20270704, 20270804, 20271004, 20271104, 20280104, 20261228};
        for (int d : ds) {
            c.put(d, d % 1000, d % 1000 + 5, 1);
        }
        assertEquals(ds.length, c.pillarCount());
        for (int i = 1; i < c.pillarCount(); i++) {
            assertTrue(c.pillarDate(i - 1) < c.pillarDate(i));
        }
    }
}
