package com.turing.md.adapter.t360;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LpStreamsTest {

    private static final long S = 1_000_000_000L;

    @Test
    void tracksLiveStreamsPerSymbol() {
        LpStreams s = new LpStreams();
        s.onLadder("EUR/USD", "BankB", true, 1);
        s.onLadder("EUR/USD", "BankA", true, 2);
        s.onLadder("USD/JPY", "BankA", true, 3);
        s.onLadder("EUR/USD", "BankA", true, 4);
        assertEquals(List.of("BankA", "BankB"), s.lpsFor("EUR/USD"));
        assertEquals(3, s.liveCount());
        s.onLadder("EUR/USD", "BankB", false, 5);
        s.onLadder("USD/JPY", "BankA", false, 6);
        s.onLadder("GBP/USD", "BankC", false, 7);
        assertEquals(List.of("BankA"), s.lpsFor("EUR/USD"));
        assertEquals(List.of(), s.lpsFor("USD/JPY"));
        assertEquals(1, s.liveCount());
    }

    @Test
    void disconnectWithdrawsEverythingLive() {
        RawCapture cap = new RawCapture();
        LpStreams s = new LpStreams();
        s.onLadder("EUR/USD", "BankA", true, 1);
        s.onLadder("EUR/USD", "BankB", true, 1);
        s.onLadder("USD/JPY", "BankA", true, 1);
        s.onLadder("USD/JPY", "BankA", false, 2);
        assertEquals(2, s.withdrawAll(cap.writer, 3, "session down"));
        List<String> out = cap.drain();
        assertEquals(2, out.size());
        assertEquals(true, out.contains("QUOTE_CANCEL EUR/USD BankA n=0 quote=session down"));
        assertEquals(true, out.contains("QUOTE_CANCEL EUR/USD BankB n=0 quote=session down"));
        assertEquals(0, s.liveCount());
        assertEquals(0, s.withdrawAll(cap.writer, 4, "again"));
        assertEquals(2, s.withdrawnOnDisconnect());
    }

    @Test
    void quietStreams() {
        LpStreams s = new LpStreams();
        s.onLadder("EUR/USD", "BankA", true, 0);
        s.onLadder("EUR/USD", "BankB", true, 0);
        s.onLadder("EUR/USD", "BankB", true, 25 * S);
        List<LpStreams.Stream> q = s.quietFor(31 * S, 30 * S);
        assertEquals(1, q.size());
        assertEquals("BankA", q.get(0).lp());
        assertEquals(1, q.get(0).ladders());
        assertEquals(2, s.quietFor(60 * S, 30 * S).size());
    }
}
