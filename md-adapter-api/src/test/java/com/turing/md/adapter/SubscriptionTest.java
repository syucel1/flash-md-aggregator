package com.turing.md.adapter;

import com.turing.md.common.CcyPair;
import com.turing.md.common.calendar.Tenor;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SubscriptionTest {

    @Test
    void tenorsAreCanonical() {
        assertEquals(Subscription.forward("EURUSD", "1M"), Subscription.forward("EURUSD", "M1"));
        assertEquals("SN", Subscription.forward("EURUSD", "C").tenor());
        assertEquals("SP", new Subscription(CcyPair.parse("EURUSD"), null).tenor());
        assertEquals("SP", new Subscription(CcyPair.parse("EURUSD"), "0").tenor());
        assertTrue(Subscription.spot("GBPUSD").isSpot());
        assertFalse(Subscription.forward("GBPUSD", "1W").isSpot());
        assertEquals(Tenor.parse("1W"), Subscription.forward("GBPUSD", "1W").tenorValue());
    }

    @Test
    void parseConfigForm() {
        assertEquals(Subscription.spot("EURUSD"), Subscription.parse("EURUSD"));
        assertEquals(Subscription.forward("EURUSD", "1M"), Subscription.parse(" EUR/USD.1M "));
        assertEquals("EURUSD.3M", Subscription.parse("EURUSD.3m").toString());
        assertThrows(IllegalArgumentException.class, () -> Subscription.parse("EURUSD.BROKEN"));
        assertThrows(IllegalArgumentException.class, () -> Subscription.parse("EURUSD.soon"));
        assertThrows(IllegalArgumentException.class, () -> Subscription.parse("EURXYZ.1M"));
    }

    @Test
    void setSplitsSpotAndForwards() {
        SubscriptionSet s = SubscriptionSet.of(Subscription.spot("EURUSD"), Subscription.parse("EURUSD.1M"),
                Subscription.parse("EURUSD.M1"), Subscription.parse("GBPUSD.SN"));
        assertEquals(3, s.size(), "1M and M1 are the same subscription");
        assertEquals(Set.of(Subscription.spot("EURUSD")), s.spot());
        assertEquals(2, s.forwards().size());
    }
}
