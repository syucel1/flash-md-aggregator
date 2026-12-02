package com.turing.md.adapter.t360;

import com.turing.md.adapter.VenueConfig;
import com.turing.md.adapter.fix.BookDecoder;
import com.turing.md.adapter.fix.view.TagValueMessage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 360T style ladders end to end through BookDecoder with the 360T plug-ins. */
class T360DialectTest {

    private static VenueConfig venue(Map<String, String> props) {
        return new VenueConfig(2, "360T", "localhost", 7000, "TURINGMD", "360T", 30, props);
    }

    private static String ladder(String provider, String cond) {
        return "8=FIX.4.4|35=W|34=5|55=EUR/USD|453=1|448=" + provider + "|447=D|452=35|268=4"
                + "|269=0|270=1.08490|271=1000000|276=" + cond + "|299=Q1"
                + "|269=0|270=1.08485|271=5000000|276=" + cond
                + "|269=1|270=1.08502|271=1000000|276=A"
                + "|269=1|270=1.08508|271=5000000|276=A|";
    }

    @Test
    void ladderPerProviderMappedToOurLpNames() {
        RawCapture cap = new RawCapture();
        T360Dialect d = new T360Dialect(T360Settings.from(venue(Map.of("lpMap", "BANKA.LDN=BankA, BNKB=BankB"))),
                new LpDirectory(LpDirectory.parse("BANKA.LDN=BankA, BNKB=BankB"), id -> { }));
        BookDecoder dec = new BookDecoder(cap.writer, s -> { }, d.decoderOptions());
        dec.onMessage(TagValueMessage.parse(ladder("BANKA.LDN", "A")), 100);
        dec.onMessage(TagValueMessage.parse(ladder("BNKB", "A")), 101);
        dec.onMessage(TagValueMessage.parse(ladder("NOBODY", "A")), 102);
        assertEquals(List.of("QUOTE EUR/USD BankA n=4 quote=Q1", "QUOTE EUR/USD BankB n=4 quote=Q1"), cap.drain());
        assertEquals(100 + 2_000_000_000L, cap.expiries.get(0).longValue(), "default validity");
        assertEquals(1, dec.stats().unknownLp());
    }

    @Test
    void indicativeRungsAreDroppedAndAllIndicativeWithdraws() {
        RawCapture cap = new RawCapture();
        T360Dialect d = new T360Dialect(T360Settings.from(venue(Map.of())), new LpDirectory(Map.of(), id -> { }));
        BookDecoder dec = new BookDecoder(cap.writer, s -> { }, d.decoderOptions());
        dec.onMessage(TagValueMessage.parse(ladder("BANKA", "B")), 1);
        dec.onMessage(TagValueMessage.parse("35=W|34=6|55=EUR/USD|453=1|448=BANKA|452=35|268=1|269=0|270=1.1|271=1000000|276=B|"), 2);
        dec.onMessage(TagValueMessage.parse("35=W|34=7|55=EUR/USD|453=1|448=BANKA|452=35|268=0|"), 3);
        assertEquals(List.of("QUOTE EUR/USD BANKA n=2 quote=Q1", "QUOTE_CANCEL EUR/USD BANKA n=0",
                "QUOTE_CANCEL EUR/USD BANKA n=0"), cap.drain());
        assertEquals(3, dec.stats().filtered());
    }

    @Test
    void providerFromACustomTag() {
        RawCapture cap = new RawCapture();
        T360Settings s = T360Settings.from(venue(Map.of("lpSource", "tag", "lpTag", "7600", "firmConditions", "A, C")));
        T360Dialect d = new T360Dialect(s, new LpDirectory(Map.of(), id -> { }));
        BookDecoder dec = new BookDecoder(cap.writer, x -> { }, d.decoderOptions());
        dec.onMessage(TagValueMessage.parse("35=W|34=1|55=USD/JPY|7600=BANKC|268=2|269=0|270=151.1|271=1000000|276=C"
                + "|269=1|270=151.2|271=1000000|"), 1);
        assertEquals(List.of("QUOTE USD/JPY BANKC n=2"), cap.drain());
    }

    @Test
    void ladderListenerSeesLiveAndWithdrawn() {
        RawCapture cap = new RawCapture();
        LpStreams streams = new LpStreams();
        T360Dialect d = new T360Dialect(T360Settings.from(venue(Map.of())), new LpDirectory(Map.of(), id -> { }));
        BookDecoder dec = new BookDecoder(cap.writer, x -> { }, d.decoderOptions());
        dec.ladderListener(streams::onLadder);
        dec.onMessage(TagValueMessage.parse(ladder("BANKA", "A")), 1);
        dec.onMessage(TagValueMessage.parse(ladder("BANKB", "A")), 1);
        assertEquals(List.of("BANKA", "BANKB"), streams.lpsFor("EUR/USD"));
        dec.onMessage(TagValueMessage.parse("35=W|34=9|55=EUR/USD|453=1|448=BANKA|452=35|268=0|"), 2);
        assertEquals(List.of("BANKB"), streams.lpsFor("EUR/USD"));
    }
}
