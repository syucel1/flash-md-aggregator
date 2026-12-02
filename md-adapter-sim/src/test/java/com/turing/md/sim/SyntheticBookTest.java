package com.turing.md.sim;

import org.junit.jupiter.api.Test;

import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SyntheticBookTest {

    private static final long[] SIZES = {1_000_000, 2_000_000, 5_000_000, 10_000_000};

    /** Applying the published changes to an empty mirror must always reproduce the book exactly. */
    @Test
    void changesReproduceTheBook() {
        SyntheticBook b = new SyntheticBook(42, 105_312, 10, 2, SIZES);
        TreeMap<Long, Long> bids = new TreeMap<>();
        TreeMap<Long, Long> asks = new TreeMap<>();
        for (int i = 0; i < b.depth(); i++) {
            bids.put(b.bidPrice(i), b.bidSize(i));
            asks.put(b.askPrice(i), b.askSize(i));
        }
        for (int step = 0; step < 20_000; step++) {
            for (SyntheticBook.Change c : b.step()) {
                TreeMap<Long, Long> side = c.side() == 0 ? bids : asks;
                if (c.action() == SyntheticBook.Change.DELETE) {
                    assertNotNull(side.remove(c.priceTicks()), "delete of unknown level at step " + step);
                } else {
                    side.put(c.priceTicks(), c.size());
                }
            }
            assertEquals(b.depth(), bids.size());
            assertEquals(b.depth(), asks.size());
            assertTrue(bids.lastKey() < asks.firstKey(), "book crossed at step " + step);
            for (int i = 0; i < b.depth(); i++) {
                assertEquals(b.bidSize(i), (long) bids.get(b.bidPrice(i)));
                assertEquals(b.askSize(i), (long) asks.get(b.askPrice(i)));
            }
        }
    }

    @Test
    void sameSeedSameBook() {
        SyntheticBook a = new SyntheticBook(7, 1_000, 5, 3, SIZES);
        SyntheticBook c = new SyntheticBook(7, 1_000, 5, 3, SIZES);
        for (int i = 0; i < 1_000; i++) {
            a.step();
            c.step();
        }
        assertEquals(a.midTicks(), c.midTicks());
        for (int i = 0; i < 5; i++) {
            assertEquals(a.bidSize(i), c.bidSize(i));
            assertEquals(a.askPrice(i), c.askPrice(i));
        }
    }
}
