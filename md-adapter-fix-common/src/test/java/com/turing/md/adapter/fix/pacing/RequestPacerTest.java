package com.turing.md.adapter.fix.pacing;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestPacerTest {

    private static final long MS = 1_000_000L;

    @Test
    void drainsAtTheThrottleRateInOrder() {
        RequestPacer<String> p = new RequestPacer<>(new RequestThrottle(10, 2, 0), 100);
        for (int i = 0; i < 5; i++) {
            p.offer("k" + i, "req" + i);
        }
        List<String> out = new ArrayList<>();
        assertEquals(2, p.drain(0, out::add));
        assertEquals(List.of("req0", "req1"), out);
        assertEquals(0, p.drain(50 * MS, out::add));
        assertEquals(1, p.drain(100 * MS, out::add));
        assertEquals(2, p.drain(300 * MS, out::add));
        assertEquals(List.of("req0", "req1", "req2", "req3", "req4"), out);
        assertEquals(0, p.pending());
        assertEquals(5, p.sent());
    }

    @Test
    void sameKeyIsCoalescedKeepingItsPlaceInTheQueue() {
        RequestPacer<String> p = new RequestPacer<>(new RequestThrottle(1, 10, 0), 100);
        p.offer("snap:EUR/USD", "a");
        p.offer("snap:GBP/USD", "b");
        p.offer("snap:EUR/USD", "c");
        p.offer("snap:EUR/USD", "d");
        List<String> out = new ArrayList<>();
        p.drain(0, out::add);
        assertEquals(List.of("d", "b"), out);
        assertEquals(2, p.coalesced());
    }

    @Test
    void afterSendingAKeyCanBeQueuedAgain() {
        RequestPacer<String> p = new RequestPacer<>(new RequestThrottle(1, 10, 0), 100);
        p.offer("k", "first");
        List<String> out = new ArrayList<>();
        p.drain(0, out::add);
        p.offer("k", "second");
        p.drain(0, out::add);
        assertEquals(List.of("first", "second"), out);
        assertEquals(0, p.coalesced());
    }

    @Test
    void capacityAndClear() {
        RequestPacer<String> p = new RequestPacer<>(new RequestThrottle(1, 1, 0), 2);
        assertTrue(p.offer("a", "a"));
        assertTrue(p.offer("b", "b"));
        assertFalse(p.offer("c", "c"));
        assertTrue(p.offer("a", "a2"), "coalescing still works when full");
        assertEquals(1, p.rejected());
        assertEquals(2, p.clear());
        assertEquals(0, p.pending());
        assertEquals(Long.MAX_VALUE, p.nanosUntilNext(0));
    }
}
