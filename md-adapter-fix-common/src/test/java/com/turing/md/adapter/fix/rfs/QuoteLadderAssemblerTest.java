package com.turing.md.adapter.fix.rfs;

import com.turing.md.schema.raw.RawMdEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class QuoteLadderAssemblerTest {

    private static final QuoteLadderAssembler.LadderKey BANK_A = new QuoteLadderAssembler.LadderKey("EUR/USD", "1M", "BankA");

    private static QuoteLadderAssembler.BandQuote band(long size, long bid, long ask, long validUntil) {
        return new QuoteLadderAssembler.BandQuote(size, new QuoteLadderAssembler.Px(bid, -6), new QuoteLadderAssembler.Px(ask, -6),
                "Q" + size, validUntil);
    }

    @Test
    void bandsMergeIntoOneLadderPerLp() {
        RawCapture cap = new RawCapture();
        QuoteLadderAssembler a = new QuoteLadderAssembler(cap.writer);
        a.onQuote(BANK_A, band(5_000_000, 1_086_150, 1_086_290, 0), 20270104, null, false, 0, 1);
        a.onQuote(BANK_A, band(1_000_000, 1_086_180, 1_086_250, 0), 20270104, null, false, 0, 2);
        a.onQuote(BANK_A, band(1_000_000, 1_086_170, 1_086_260, 0), 20270104, null, false, 0, 3);
        List<String> out = cap.drain();
        assertEquals(3, out.size());
        assertEquals("QUOTE EUR/USD 1M BankA b1m@1086170e-6 a1m@1086260e-6 b5m@1086150e-6 a5m@1086290e-6", out.get(2),
                "bands smallest first, replaced band in place");
        RawMdEvent e = cap.last();
        assertEquals(20270104, e.settlDate());
        assertEquals("Q5000000", e.quoteRef().toString());
        assertEquals(List.of(1_000_000L, 5_000_000L), a.bandsOf(BANK_A));
    }

    @Test
    void cancelsAndStreamGone() {
        RawCapture cap = new RawCapture();
        QuoteLadderAssembler a = new QuoteLadderAssembler(cap.writer);
        QuoteLadderAssembler.LadderKey bankB = new QuoteLadderAssembler.LadderKey("EUR/USD", "1M", "BankB");
        a.onQuote(BANK_A, band(1_000_000, 1, 2, 0), 0, null, false, 0, 1);
        a.onQuote(BANK_A, band(5_000_000, 1, 2, 0), 0, null, false, 0, 1);
        a.onQuote(bankB, band(5_000_000, 1, 2, 0), 0, null, false, 0, 1);
        a.onCancel(BANK_A, 1_000_000, 2);
        assertEquals(List.of(5_000_000L), a.bandsOf(BANK_A));
        a.onCancel(BANK_A, 1_000_000, 2); // already gone: nothing published
        int before = cap.drain().size();
        a.onStreamGone(new RfsStreamKey("EUR/USD", "1M", 5_000_000), 3);
        List<String> out = cap.drain();
        assertEquals(before + 2, out.size(), "both LPs lose the 5m band");
        assertEquals("QUOTE_CANCEL EUR/USD 1M BankA", out.get(out.size() - 2));
        assertEquals(0, a.ladderCount());
        assertEquals(2, a.withdrawals());
    }

    @Test
    void expiryUsesTheEarliestBandAndRemovesStaleBands() {
        RawCapture cap = new RawCapture();
        QuoteLadderAssembler a = new QuoteLadderAssembler(cap.writer);
        a.onQuote(BANK_A, band(1_000_000, 1, 2, 500), 0, null, false, 0, 1);
        a.onQuote(BANK_A, band(5_000_000, 1, 2, 900), 0, null, false, 0, 1);
        assertEquals(500, cap.last().expiryNs());
        assertEquals(0, a.expire(499));
        assertEquals(1, a.expire(500));
        assertEquals(900, cap.last().expiryNs());
        assertEquals(1, a.expire(1_000));
        assertEquals(RawMdEvent.Kind.QUOTE_CANCEL, cap.last().kind());
        assertEquals(2, a.expiredBands());
    }

    @Test
    void pointsSpotRefAndOneSidedBands() {
        RawCapture cap = new RawCapture();
        QuoteLadderAssembler a = new QuoteLadderAssembler(cap.writer);
        a.onQuote(BANK_A, new QuoteLadderAssembler.BandQuote(1_000_000, new QuoteLadderAssembler.Px(1230, -2), null, "q", 0),
                0, new QuoteLadderAssembler.Px(1084975, -6), true, 0, 1);
        RawMdEvent e = cap.last();
        assertEquals(true, e.isPoints());
        assertEquals(1084975, e.spotRefMantissa());
        assertEquals(1, e.entryCount());
        a.onQuote(BANK_A, new QuoteLadderAssembler.BandQuote(1_000_000, null, null, "q", 0), 0, null, true, 0, 2);
        assertEquals(RawMdEvent.Kind.QUOTE_CANCEL, cap.last().kind(), "both sides pulled");
    }

    @Test
    void withdrawAllOnSessionLoss() {
        RawCapture cap = new RawCapture();
        QuoteLadderAssembler a = new QuoteLadderAssembler(cap.writer);
        a.onQuote(BANK_A, band(1_000_000, 1, 2, 0), 0, null, false, 0, 1);
        a.onQuote(new QuoteLadderAssembler.LadderKey("EUR/USD", "SN", "BankA"), band(1_000_000, 1, 2, 0), 0, null, false, 0, 1);
        assertEquals(2, a.withdrawAll(5));
        assertEquals(0, a.ladderCount());
        assertEquals(RawMdEvent.Kind.QUOTE_CANCEL, cap.last().kind());
    }
}
