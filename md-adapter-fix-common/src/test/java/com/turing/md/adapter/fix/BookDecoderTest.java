package com.turing.md.adapter.fix;

import com.turing.md.adapter.fix.view.FixFieldMissing;
import com.turing.md.adapter.fix.view.FixView;
import com.turing.md.adapter.fix.view.TagValueMessage;
import com.turing.md.common.InstrumentState;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BookDecoderTest {

    private static final String HDR = "8=FIX.4.4|9=0|";

    private static FixView fix(String body) {
        return TagValueMessage.parse(HDR + body);
    }

    private static String snapshot(String symbol, int seq, int rptSeq) {
        return "35=W|34=" + seq + "|52=20261202-10:15:30.250|55=" + symbol + "|268=4"
                + "|269=0|270=1.08495|271=1000000|83=" + rptSeq
                + "|269=0|270=1.08490|271=3000000|83=" + rptSeq
                + "|269=1|270=1.08500|271=2000000|83=" + rptSeq
                + "|269=1|270=1.08505|271=5000000|83=" + rptSeq + "|";
    }

    @Test
    void snapshotBecomesOneRawSnapshotWithAllLevels() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        assertTrue(d.onMessage(fix(snapshot("EUR/USD", 3, 10)), 5L));

        CapturedRaw.Event e = cap.last();
        assertEquals(RawMdEvent.Kind.SNAPSHOT, e.kind());
        assertEquals("EUR/USD", e.symbol());
        assertEquals(3, e.venueSeq());
        assertEquals(4, e.entries().size());
        assertEquals(0, e.entries().get(0).side());
        assertEquals(1.08495, e.entries().get(0).px(), 1e-9);
        assertEquals(1_000_000, e.entries().get(0).size(), 1e-6);
        assertEquals(1, e.entries().get(3).side());
        assertEquals(3, e.entries().get(3).position());
        assertTrue(EventFlags.isSet(e.flags(), EventFlags.LAST_IN_BATCH));
        assertEquals(1, d.stats().snapshots());
    }

    @Test
    void incrementalGroupsAreSplitPerSymbol() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        d.onMessage(fix(snapshot("EUR/USD", 1, 10)), 1);
        d.onMessage(fix(snapshot("USD/JPY", 2, 20)), 1);
        d.onMessage(fix("35=X|34=3|268=3"
                + "|279=1|269=0|55=EUR/USD|270=1.08495|271=4000000|83=11"
                + "|279=0|269=1|55=USD/JPY|270=151.250|271=1000000|83=21"
                + "|279=2|269=1|270=151.255|271=0|83=22|"), 2);
        cap.drain();
        assertEquals(4, cap.events.size());
        CapturedRaw.Event eur = cap.events.get(2);
        CapturedRaw.Event jpy = cap.events.get(3);
        assertEquals("EUR/USD", eur.symbol());
        assertEquals(1, eur.entries().size());
        assertEquals(1, eur.entries().get(0).action());
        assertFalse(EventFlags.isSet(eur.flags(), EventFlags.LAST_IN_BATCH), "only the last run closes the batch");
        assertEquals("USD/JPY", jpy.symbol());
        assertEquals(2, jpy.entries().size(), "symbol carried over from the previous entry");
        assertEquals(2, jpy.entries().get(1).action());
        assertTrue(EventFlags.isSet(jpy.flags(), EventFlags.LAST_IN_BATCH));
    }

    @Test
    void rptSeqGapDropsIncrementalsUntilTheNextSnapshot() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        d.onMessage(fix(snapshot("EUR/USD", 1, 10)), 1);
        d.onMessage(fix("35=X|34=2|268=1|279=1|269=0|55=EUR/USD|270=1.08495|271=1|83=11|"), 2);
        d.onMessage(fix("35=X|34=3|268=1|279=1|269=0|55=EUR/USD|270=1.08495|271=2|83=14|"), 3); // gap 12..13
        d.onMessage(fix("35=X|34=4|268=1|279=1|269=0|55=EUR/USD|270=1.08495|271=3|83=15|"), 4); // dropped
        cap.drain();
        assertEquals(java.util.List.of("EUR/USD"), cap.snapshotRequests);
        assertEquals(RawSessionEvent.Type.GAP_DETECTED, cap.sessions.get(0).type());
        assertEquals(2, cap.events.size(), "snapshot + first incremental only");
        assertEquals(1, d.stats().droppedWhileRecovering());
        assertEquals(1, d.gaps());

        d.onMessage(fix(snapshot("EUR/USD", 5, 20)), 5);
        d.onMessage(fix("35=X|34=6|268=1|279=1|269=0|55=EUR/USD|270=1.08495|271=9|83=21|"), 6);
        cap.drain();
        assertEquals(RawSessionEvent.Type.RECOVERED, cap.sessions.get(1).type());
        assertEquals(4, cap.events.size());
        assertEquals(9, cap.last().entries().get(0).size(), 1e-9);
    }

    @Test
    void duplicateRptSeqIsIgnored() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        d.onMessage(fix(snapshot("EUR/USD", 1, 10)), 1);
        d.onMessage(fix("35=X|34=2|268=1|279=1|269=0|55=EUR/USD|270=1.08495|271=1|83=11|"), 2);
        d.onMessage(fix("35=X|34=3|268=1|279=1|269=0|55=EUR/USD|270=1.08495|271=2|83=11|"), 3);
        cap.drain();
        assertEquals(2, cap.events.size());
        assertTrue(cap.sessions.isEmpty());
    }

    @Test
    void sessionLossPutsEverySymbolBackIntoRecovery() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        d.onMessage(fix(snapshot("EUR/USD", 1, 10)), 1);
        d.onSessionLost();
        d.onMessage(fix("35=X|34=2|268=1|279=1|269=0|55=EUR/USD|270=1.08495|271=1|83=11|"), 2);
        cap.drain();
        assertEquals(1, cap.events.size());
        d.onMessage(fix(snapshot("EUR/USD", 3, 30)), 3);
        cap.drain();
        assertEquals(RawSessionEvent.Type.RECOVERED, cap.sessions.get(0).type());
    }

    @Test
    void tradesAreCountedButNotBooked() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        d.onMessage(fix("35=W|34=1|55=GBP/USD|268=2|269=0|270=1.2650|271=1000000|269=2|270=1.2651|271=500000|"), 1);
        assertEquals(1, cap.last().entries().size());
        assertEquals(1, d.stats().trades());
    }

    @Test
    void mboEntryIdsAreHashedAndNeverZero() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        d.onMessage(fix("35=W|34=1|55=EUR/USD|268=2|269=0|278=ORD-1|270=1.1|271=1000000|269=0|278=ORD-2|270=1.1|271=2000000|"), 1);
        CapturedRaw.Event e = cap.last();
        long a = e.entries().get(0).entryId();
        long b = e.entries().get(1).entryId();
        assertNotEquals(0, a);
        assertNotEquals(a, b);
        assertEquals(BookDecoder.entryIdOf("ORD-1"), a);
        assertTrue(a > 0, "62 bits, positive");
    }

    @Test
    void ladderModeEmitsQuotesWithLpAndExpiry() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder.LpResolver lp = BookDecoder.LpResolver.partyRole(35);
        BookDecoder d = cap.decoder(BookDecoder.Options.ladders(lp, 0));
        d.onMessage(TagValueMessage.parse(HDR + "35=W|34=7|55=EUR/USD|63=0|268=2"
                + "|269=0|270=1.08490|271=1000000|299=Q-77|126=20261202-10:15:31.000|453=1|448=BANK_A|447=D|452=35"
                + "|269=1|270=1.08502|271=1000000|299=Q-77|453=1|448=BANK_A|447=D|452=35|",
                com.turing.md.adapter.fix.view.GroupDictionary.fix44SnapshotGroups()), 1);
        CapturedRaw.Event e = cap.last();
        assertEquals(RawMdEvent.Kind.QUOTE, e.kind());
        assertEquals("BANK_A", e.lp());
        assertEquals("Q-77", e.quoteRef());
        assertEquals("0", e.tenor());
        assertEquals(BookDecoder.parseUtc("20261202-10:15:31.000"), e.expiryNs());
        assertEquals(1, d.stats().ladders());
        assertEquals(0, d.stats().snapshots());
    }

    @Test
    void ladderWithoutExpireTimeGetsTheDefaultValidity() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.ladders(BookDecoder.LpResolver.NONE, 250_000_000L));
        d.onMessage(fix("35=W|34=1|55=EUR/USD|268=1|269=0|270=1.08490|271=1000000|"), 1_000L);
        assertEquals(1_000L + 250_000_000L, cap.last().expiryNs());
    }

    @Test
    void emptyOrFullyFilteredLadderIsAWithdrawal() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder.EntryFilter firmOnly = g -> g.getChar(276, 'A') == 'A';
        BookDecoder d = cap.decoder(BookDecoder.Options.ladders(BookDecoder.LpResolver.tag(7001), 0).withEntries(firmOnly));
        d.onMessage(fix("35=W|34=1|55=EUR/USD|7001=BankA|268=0|"), 1);
        d.onMessage(fix("35=W|34=2|55=EUR/USD|7001=BankB|268=2|269=0|270=1.1|271=1000000|276=B|269=1|270=1.2|271=1000000|276=B|"), 2);
        d.onMessage(fix("35=W|34=3|55=EUR/USD|7001=BankC|268=2|269=0|270=1.1|271=1000000|276=A|269=1|270=1.2|271=1000000|276=B|"), 3);
        cap.drain();
        assertEquals(RawMdEvent.Kind.QUOTE_CANCEL, cap.events.get(0).kind());
        assertEquals("BankA", cap.events.get(0).lp());
        assertEquals(RawMdEvent.Kind.QUOTE_CANCEL, cap.events.get(1).kind());
        assertEquals(RawMdEvent.Kind.QUOTE, cap.events.get(2).kind());
        assertEquals(1, cap.events.get(2).entries().size());
        assertEquals(2, d.stats().withdrawals());
        assertEquals(3, d.stats().filtered());
    }

    @Test
    void unknownLpIsDroppedAndCounted() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder.LpResolver known = (m, g) -> "BANKA".equals(m.getString(7001, "")) ? "BankA" : null;
        BookDecoder d = cap.decoder(BookDecoder.Options.ladders(known, 0));
        d.onMessage(fix("35=W|34=1|55=EUR/USD|7001=WHO|268=1|269=0|270=1.1|271=1000000|"), 1);
        d.onMessage(fix("35=W|34=2|55=EUR/USD|7001=BANKA|268=1|269=0|270=1.1|271=1000000|"), 2);
        cap.drain();
        assertEquals(1, cap.events.size());
        assertEquals("BankA", cap.events.get(0).lp());
        assertEquals(1, d.stats().unknownLp());
    }

    @Test
    void securityStatusMapsToInstrumentStates() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        d.onMessage(fix("35=f|34=1|55=EUR/USD|326=2|"), 1);
        d.onMessage(fix("35=f|34=2|55=EUR/USD|326=17|"), 2);
        d.onMessage(fix("35=f|34=3|55=EUR/USD|326=20|"), 3);
        d.onMessage(fix("35=f|34=4|55=EUR/USD|326=99|"), 4); // unknown, ignored
        d.onMessage(fix("35=f|34=5|55=EUR/USD|"), 5); // no status, ignored
        cap.drain();
        assertEquals(3, cap.events.size());
        assertEquals(InstrumentState.HALTED.code(), cap.events.get(0).statusCode());
        assertEquals(InstrumentState.OPEN.code(), cap.events.get(1).statusCode());
        assertEquals(InstrumentState.CLOSED.code(), cap.events.get(2).statusCode());
        assertEquals(RawMdEvent.Kind.SECURITY_STATUS, cap.events.get(0).kind());
    }

    @Test
    void unknownMessageTypesAreNotHandled() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        assertFalse(d.onMessage(fix("35=Y|34=1|262=REQ1|281=0|"), 1));
    }

    @Test
    void malformedMessageIsCountedAndNothingHalfWrittenIsPublished() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        assertThrows(FixFieldMissing.class, () -> d.onMessage(fix("35=W|34=1|268=1|269=0|270=1.1|271=1|"), 1));
        assertThrows(FixFieldMissing.class, () -> d.onMessage(fix("35=X|34=2|268=1|279=0|269=0|270=1.1|271=1|"), 1));
        assertEquals(2, d.stats().malformed());
        d.onMessage(fix(snapshot("EUR/USD", 3, 1)), 3);
        cap.drain();
        assertEquals(1, cap.events.size(), "writer was left usable");
    }

    @Test
    void settlementDateIsCarriedForForwards() {
        CapturedRaw cap = new CapturedRaw();
        BookDecoder d = cap.decoder(BookDecoder.Options.book());
        d.onMessage(fix("35=W|34=1|55=EUR/USD|64=20270115|63=M1|268=1|269=0|270=1.0901|271=1000000|"), 1);
        CapturedRaw.Event e = cap.last();
        assertEquals(20270115, e.settlDate());
        assertEquals("M1", e.tenor());
    }

    @Test
    void lpResolversLookOnTheEntryThenTheMessage() {
        FixView m = fix("35=W|55=EUR/USD|453=1|448=MSG_LP|452=35|7001=STREAM9|268=2"
                + "|269=0|270=1|453=1|448=ENTRY_LP|452=35|269=1|270=2|453=1|448=EXEC|452=1|");
        BookDecoder.LpResolver byRole = BookDecoder.LpResolver.partyRole(35);
        assertEquals("ENTRY_LP", byRole.lpName(m, m.group(268, 0)));
        assertEquals("MSG_LP", byRole.lpName(m, m.group(268, 1)), "role 1 on the entry doesn't count");
        assertEquals("STREAM9", BookDecoder.LpResolver.tag(7001).lpName(m, m.group(268, 0)));
        assertEquals("", BookDecoder.LpResolver.tag(7002).lpName(m, m.group(268, 0)));
    }

    @Test
    void parseUtcHandlesBothPrecisionsAndRubbish() {
        assertEquals(BookDecoder.parseUtc("20261202-10:15:30") + 250_000_000L, BookDecoder.parseUtc("20261202-10:15:30.250"));
        assertEquals(0, BookDecoder.parseUtc("yesterday"));
    }
}
