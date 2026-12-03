package com.turing.md.adapter.fix.rfs;

import com.turing.md.adapter.fix.BookDecoder;
import com.turing.md.adapter.fix.view.TagValueMessage;
import com.turing.md.schema.raw.RawMdEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RfsQuoteDecoderTest {

    private static final long S = 1_000_000_000L;
    private static final RfsStreamKey ONE_M_1M = new RfsStreamKey("EUR/USD", "1M", 1_000_000);
    private static final RfsStreamKey ONE_M_5M = new RfsStreamKey("EUR/USD", "1M", 5_000_000);

    private final RawCapture cap = new RawCapture();
    private final RfsStreams streams = new RfsStreams("360T", RfsStreams.Timings.defaults());
    private final QuoteLadderAssembler ladders = new QuoteLadderAssembler(cap.writer);
    private final String id1;
    private final String id5;

    RfsQuoteDecoderTest() {
        streams.desired(Set.of(ONE_M_1M, ONE_M_5M));
        List<RfsStreams.Action> a = streams.due(0);
        id1 = ((RfsStreams.Request) a.get(0)).key().equals(ONE_M_1M) ? ((RfsStreams.Request) a.get(0)).reqId()
                : ((RfsStreams.Request) a.get(1)).reqId();
        id5 = id1.equals(((RfsStreams.Request) a.get(0)).reqId()) ? ((RfsStreams.Request) a.get(1)).reqId()
                : ((RfsStreams.Request) a.get(0)).reqId();
    }

    private RfsQuoteDecoder decoder(RfsQuoteDecoder.PointsUnit unit, long validity) {
        // like the 360T dialect: a quote nobody can be attributed to is unknown, not "the venue"
        BookDecoder.LpResolver lp = (m, e) -> {
            String name = BookDecoder.LpResolver.partyRole(35).lpName(m, e);
            return name.isEmpty() ? null : name;
        };
        return new RfsQuoteDecoder(ladders, streams, lp, unit, sym -> 4, validity);
    }

    private static TagValueMessage msg(String body) {
        return TagValueMessage.parse("8=FIX.4.4|" + body);
    }

    @Test
    void outrightQuotesFromTwoBandsBecomeOneLadder() {
        RfsQuoteDecoder d = decoder(RfsQuoteDecoder.PointsUnit.RATE, 0);
        d.onMessage(msg("35=S|34=1|131=" + id1 + "|117=QA1|55=EUR/USD|64=20270104|132=1.086180|133=1.086250|134=1000000"
                + "|135=1000000|188=1.08495|190=1.08500|62=20261202-15:00:05.000|453=1|448=BankA|452=35|"), 10);
        d.onMessage(msg("35=S|34=2|131=" + id5 + "|117=QA5|55=EUR/USD|64=20270104|132=1.086150|133=1.086290"
                + "|453=1|448=BankA|452=35|"), 11);
        List<String> out = cap.drain();
        assertEquals("QUOTE EUR/USD 1M BankA b1m@1086180e-6 a1m@1086250e-6 b5m@1086150e-6 a5m@1086290e-6", out.get(1));
        RawMdEvent e = cap.last();
        assertEquals(20270104, e.settlDate());
        assertEquals(1084975L, e.spotRefMantissa(), "mid of 188 / 190 with one extra digit");
        assertEquals(-6, e.spotRefExponent());
        assertEquals(BookDecoder.parseUtc("20261202-15:00:05.000"), e.expiryNs());
        assertEquals(RfsStreams.State.ACTIVE, streams.state(ONE_M_1M));
        assertEquals(2, d.stats().quotes());
    }

    @Test
    void pointsOnlyQuotesInRateOrPips() {
        decoder(RfsQuoteDecoder.PointsUnit.RATE, 0).onMessage(msg("35=S|131=" + id1
                + "|189=0.001230|191=0.001250|453=1|448=BankA|452=35|"), 1);
        RawMdEvent e = cap.last();
        assertTrue(e.isPoints());
        assertEquals(1230, e.priceMantissa(0));
        assertEquals(-2, e.priceExponent(0), "0.001230 = 12.30 pips");

        decoder(RfsQuoteDecoder.PointsUnit.PIPS, 0).onMessage(msg("35=S|131=" + id1
                + "|189=12.3|191=12.5|453=1|448=BankB|452=35|"), 2);
        RawMdEvent p = cap.last();
        assertEquals(123, p.priceMantissa(0));
        assertEquals(-1, p.priceExponent(0));
    }

    @Test
    void defaultValidityAndSmallerAnsweredSize() {
        decoder(RfsQuoteDecoder.PointsUnit.RATE, 2 * S).onMessage(msg("35=S|131=" + id5
                + "|132=1.0861|133=1.0862|134=3000000|135=4000000|453=1|448=BankA|452=35|"), 100);
        RawMdEvent e = cap.last();
        assertEquals(100 + 2 * S, e.expiryNs());
        assertEquals(3_000_000, e.sizeMantissa(0), "band shrinks to what the LP will actually do");
    }

    @Test
    void cancelOneLpOrTheWholeStream() {
        RfsQuoteDecoder d = decoder(RfsQuoteDecoder.PointsUnit.RATE, 0);
        d.onMessage(msg("35=S|131=" + id1 + "|132=1.0861|133=1.0862|453=1|448=BankA|452=35|"), 1);
        d.onMessage(msg("35=S|131=" + id1 + "|132=1.0861|133=1.0863|453=1|448=BankB|452=35|"), 1);
        d.onMessage(msg("35=Z|131=" + id1 + "|298=5|453=1|448=BankA|452=35|"), 2);
        assertEquals("QUOTE_CANCEL EUR/USD 1M BankA", cap.drain().get(2));
        d.onMessage(msg("35=Z|131=" + id1 + "|298=4|"), 3);
        assertEquals("QUOTE_CANCEL EUR/USD 1M BankB", cap.drain().get(3));
        assertEquals(RfsStreams.State.REJECTED, streams.state(ONE_M_1M), "venue cancel -> retried later");
        assertEquals(2, d.stats().cancels());
    }

    @Test
    void rejectsAndStrangers() {
        RfsQuoteDecoder d = decoder(RfsQuoteDecoder.PointsUnit.RATE, 0);
        assertTrue(d.onMessage(msg("35=AG|131=" + id5 + "|658=1|58=unknown symbol|"), 1));
        assertEquals(RfsStreams.State.REJECTED, streams.state(ONE_M_5M));
        assertEquals("unknown symbol (1)", streams.lastReject(ONE_M_5M));
        d.onMessage(msg("35=S|131=nope|132=1|133=2|453=1|448=BankA|452=35|"), 2);
        d.onMessage(msg("35=S|131=" + id1 + "|132=1|133=2|"), 2); // no LP party
        assertEquals(1, d.stats().unknownRequest());
        assertEquals(1, d.stats().unknownLp());
        assertFalse(d.onMessage(msg("35=W|55=EUR/USD|268=0|"), 3));
        assertEquals(0, cap.drain().size());
    }
}
