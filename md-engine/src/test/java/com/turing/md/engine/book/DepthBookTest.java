package com.turing.md.engine.book;

import com.turing.md.common.BookAction;
import com.turing.md.common.Side;
import com.turing.md.testsupport.AllocationGate;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DepthBookTest {

    @Test
    void marketByPriceBasics() {
        DepthBook b = new DepthBook();
        b.apply(BookAction.NEW, Side.BID, 105_310, 105_310, 1_000_000);
        b.apply(BookAction.NEW, Side.BID, 105_320, 105_320, 2_000_000);
        b.apply(BookAction.NEW, Side.ASK, 105_330, 105_330, 3_000_000);
        assertEquals(105_320, b.bids().price(0), "best bid first");
        assertEquals(2_000_000, b.bids().qty(0));
        b.apply(BookAction.CHANGE, Side.BID, 105_320, 105_320, 5_000_000);
        assertEquals(5_000_000, b.bids().qty(0));
        assertEquals(1, b.bids().entries(0));
        b.apply(BookAction.DELETE, Side.BID, 105_320, 105_320, 0);
        assertEquals(105_310, b.bids().price(0));
        assertFalse(b.apply(BookAction.DELETE, Side.BID, 999, 999, 0));
        assertEquals(1, b.unknownDeletes());
    }

    @Test
    void venueSloppinessIsTolerated() {
        DepthBook b = new DepthBook();
        assertTrue(b.apply(BookAction.CHANGE, Side.ASK, 7, 105_330, 1_000_000), "change of unknown = new");
        assertTrue(b.apply(BookAction.NEW, Side.ASK, 7, 105_330, 2_000_000), "new of existing = change");
        assertEquals(1, b.asks().count());
        assertEquals(2_000_000, b.asks().qty(0));
        assertTrue(b.apply(BookAction.CHANGE, Side.ASK, 7, 105_330, 0), "zero size = delete");
        assertTrue(b.isEmpty());
    }

    /** MBO with price amends against a simple reference model. */
    @Test
    void randomisedAgainstReferenceModel() {
        Random rnd = new Random(2026);
        DepthBook b = new DepthBook();
        Map<Long, long[]> orders = new HashMap<>(); // key -> {side, price, qty}
        for (int step = 0; step < 200_000; step++) {
            Side side = rnd.nextBoolean() ? Side.BID : Side.ASK;
            long id = rnd.nextInt(300);
            long key = id * 2 + side.code();
            long px = side == Side.BID ? 100_000 - rnd.nextInt(40) : 100_050 + rnd.nextInt(40);
            int op = rnd.nextInt(10);
            if (op < 3) {
                b.apply(BookAction.DELETE, side, id, px, 0);
                orders.remove(key);
            } else {
                long qty = (1 + rnd.nextInt(10)) * 100_000L;
                b.apply(op < 7 ? BookAction.NEW : BookAction.CHANGE, side, id, px, qty);
                orders.put(key, new long[] {side.code(), px, qty});
            }
            if (step % 1_000 == 0) {
                check(b, orders);
            }
        }
        check(b, orders);
    }

    private static void check(DepthBook b, Map<Long, long[]> orders) {
        TreeMap<Long, long[]> bids = new TreeMap<>();
        TreeMap<Long, long[]> asks = new TreeMap<>();
        for (long[] o : orders.values()) {
            TreeMap<Long, long[]> m = o[0] == 0 ? bids : asks;
            long[] lv = m.computeIfAbsent(o[1], k -> new long[2]);
            lv[0] += o[2];
            lv[1]++;
        }
        assertEquals(orders.size(), b.entryCount());
        assertEquals(bids.size(), b.bids().count());
        assertEquals(asks.size(), b.asks().count());
        int i = 0;
        for (Map.Entry<Long, long[]> e : bids.descendingMap().entrySet()) {
            assertEquals((long) e.getKey(), b.bids().price(i));
            assertEquals(e.getValue()[0], b.bids().qty(i));
            assertEquals(e.getValue()[1], b.bids().entries(i));
            i++;
        }
        i = 0;
        for (Map.Entry<Long, long[]> e : asks.entrySet()) {
            assertEquals((long) e.getKey(), b.asks().price(i));
            assertEquals(e.getValue()[0], b.asks().qty(i));
            i++;
        }
    }

    @Test
    void steadyStateChangesAreAllocationFree() {
        DepthBook b = new DepthBook();
        for (int i = 0; i < 20; i++) {
            b.apply(BookAction.NEW, Side.BID, 100_000 - i, 100_000 - i, 1_000_000);
        }
        long[] n = {0};
        AllocationGate.assertAllocationFree("DepthBook change/delete/new", () -> {
            long px = 100_000 - (n[0]++ % 20);
            b.apply(BookAction.DELETE, Side.BID, px, px, 0);
            b.apply(BookAction.NEW, Side.BID, px, px, 2_000_000);
            b.apply(BookAction.CHANGE, Side.BID, px, px, 3_000_000);
        });
    }
}
