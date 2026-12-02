package com.turing.md.normaliser;

import com.turing.md.adapter.SymbolMapper;
import com.turing.md.common.CcyPair;
import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.Prices;
import com.turing.md.common.ProductType;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.calendar.ValueDateCalculator;
import com.turing.md.common.time.ManualClock;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessagePool;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Forward ladders: tenor resolution, outrights from points, the forward attributes, the roll. */
class NormaliserForwardTest {

    private static final int T360 = 2;
    private static final int BANK_A = SourceIds.of(T360, 1);
    private static final int BANK_B = SourceIds.of(T360, 2);
    private static final int EURUSD = CcyPair.parse("EURUSD");
    private static final long MS = 1_000_000L;

    private final InMemoryTransport transport = new InMemoryTransport();
    private final ValueDateCalculator dates = new ValueDateCalculator(HolidayCalendars.bundled());
    private ManualClock clock;
    private Normaliser normaliser;
    private long adapterSeq;

    private static long nyNanos(String local) {
        var z = LocalDateTime.parse(local).atZone(TradeDateClock.NEW_YORK).toInstant();
        return z.getEpochSecond() * 1_000_000_000L + z.getNano();
    }

    @BeforeEach
    void setUp() {
        SourceRegistry sources = new SourceRegistry()
                .add(new SourceInfo(SourceIds.venueOnly(T360), "360T", 0, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000))
                .add(new SourceInfo(BANK_A, "360T:BankA", 7, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000))
                .add(new SourceInfo(BANK_B, "360T:BankB", 8, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000));
        NormaliserConfig cfg = new NormaliserConfig(sources, HolidayCalendars.bundled(), new TradeDateClock())
                .venue(new VenueRules(T360, "360T", new SymbolMapper("SLASH"), 1).lp("BankA", BANK_A).lp("BankB", BANK_B)
                        .tenorAlias("1MO", "1M"))
                .spotRefMaxAgeMillis(2_000);
        clock = new ManualClock(nyNanos("2026-12-02T10:00:00"));
        normaliser = new Normaliser(cfg, transport.publisher(Streams.NORMALISED), clock);
    }

    private RawMdEvent ladder(String lp, String tenor) {
        RawMdEvent e = new RawMdEvent();
        e.venueId(T360).adapterSeq(++adapterSeq).venueSeq(adapterSeq).tsRecv(clock.nanos()).kind(RawMdEvent.Kind.QUOTE)
                .symbol("EUR/USD").tenor(tenor).lpName(lp).quoteRef("q" + adapterSeq).flags(EventFlags.LAST_IN_BATCH);
        return e;
    }

    /** BankA spot: 1.08495 / 1.08500 for 1m. */
    private void spot(String lp) {
        RawMdEvent e = ladder(lp, "");
        e.addEntry(0, 0, 0, 108495, -5, 1_000_000, 0, 0).addEntry(0, 1, 0, 108500, -5, 1_000_000, 0, 0);
        normaliser.onMessage(e);
    }

    private List<QuoteLadder> ladders() {
        List<QuoteLadder> out = new ArrayList<>();
        transport.subscribe(Streams.NORMALISED, (m, p) -> {
            if (m instanceof QuoteLadder) {
                MdMessage copy = MessagePool.newInstance(m.typeId());
                ByteArrayBuffer b = new ByteArrayBuffer();
                m.encode(b);
                copy.decode(b);
                out.add((QuoteLadder) copy);
            }
        }, StartPosition.earliest()).poll(Integer.MAX_VALUE);
        return out;
    }

    private QuoteLadder last() {
        List<QuoteLadder> l = ladders();
        return l.get(l.size() - 1);
    }

    @Test
    void outrightLadderIsKeyedOnTheTenorsValueDateWithForwardAttributes() {
        spot("BankA");
        RawMdEvent e = ladder("BankA", "M1"); // FIX SettlType tenor form
        e.addEntry(0, 0, 0, 1086180, -6, 1_000_000, 0, 0)   // 1.086180
         .addEntry(0, 1, 0, 1086250, -6, 1_000_000, 0, 0)   // 1.086250
         .addEntry(0, 0, 0, 1086150, -6, 5_000_000, 0, 1);
        normaliser.onMessage(e);
        QuoteLadder q = last();
        int oneMonth = dates.valueDate(EURUSD, 20261202, Tenor.parse("1M"));
        assertEquals(InstrumentKey.outright(EURUSD, oneMonth), q.header().instrument());
        assertEquals(ProductType.OUTRIGHT, InstrumentKey.product(q.header().instrument()));
        assertEquals("1M", q.tenorCode().toString());
        assertEquals(1_084_975, q.spotRef(), "mid of the venue's own spot");
        assertEquals(1_086_180 - 1_084_950, q.bidPoints(), "smallest bid rung minus spot bid");
        assertEquals(1_086_250 - 1_085_000, q.askPoints());
        assertEquals(1_086_180, q.bids().price(0), "rung prices stay outrights");
        assertEquals(1, normaliser.stats().forwardLadders());
        assertEquals(0, normaliser.stats().pointsConverted());
    }

    @Test
    void pointsOnlyLadderIsBuiltOnTheVenuesOwnSpot() {
        spot("BankA");
        RawMdEvent e = ladder("BankA", "1MO").priceKind(RawMdEvent.PRICE_POINTS); // venue alias for 1M
        e.addEntry(0, 0, 0, 1230, -2, 1_000_000, 0, 0)   // +12.30 pips
         .addEntry(0, 1, 0, 1250, -2, 1_000_000, 0, 0);  // +12.50 pips
        normaliser.onMessage(e);
        QuoteLadder q = last();
        assertEquals(1_084_950 + 1_230, q.bids().price(0));
        assertEquals(1_085_000 + 1_250, q.asks().price(0));
        assertEquals(1_230, q.bidPoints());
        assertEquals(1_250, q.askPoints());
        assertEquals("1M", q.tenorCode().toString());
        assertFalse(LiquidityAttrs.isIndicative(q.header().attrs()));
        assertEquals(1, normaliser.stats().pointsConverted());
    }

    @Test
    void venueSuppliedSpotRefWinsAndIsUsedForBothSides() {
        spot("BankA");
        RawMdEvent e = ladder("BankA", "1W").priceKind(RawMdEvent.PRICE_POINTS).spotRef(108490, -5);
        e.addEntry(0, 0, 0, 280, -2, 1_000_000, 0, 0).addEntry(0, 1, 0, 300, -2, 1_000_000, 0, 0);
        normaliser.onMessage(e);
        QuoteLadder q = last();
        assertEquals(1_084_900, q.spotRef());
        assertEquals(1_084_900 + 280, q.bids().price(0));
        assertEquals(1_084_900 + 300, q.asks().price(0));
    }

    @Test
    void venueSpotIsSharedByItsLpsButMustExist() {
        spot("BankB"); // another LP on the same venue: still that venue's spot
        RawMdEvent e = ladder("BankA", "1M").priceKind(RawMdEvent.PRICE_POINTS);
        e.addEntry(0, 0, 0, 1230, -2, 1_000_000, 0, 0);
        normaliser.onMessage(e);
        assertEquals(1, ladders().size() - 1, "venue spot is per venue, not per LP: converted");

        // a points-only ladder before the venue ever showed a spot for the pair: dropped
        Normaliser fresh = new Normaliser(newConfig(), transport.publisher("other"), clock);
        RawMdEvent x = ladder("BankA", "1M").priceKind(RawMdEvent.PRICE_POINTS);
        x.addEntry(0, 0, 0, 1230, -2, 1_000_000, 0, 0);
        fresh.onMessage(x);
        assertEquals(1, fresh.stats().pointsWithoutSpot());
        assertEquals(0, fresh.stats().ladders());
    }

    private NormaliserConfig newConfig() {
        SourceRegistry sources = new SourceRegistry()
                .add(new SourceInfo(BANK_A, "360T:BankA", 7, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000));
        return new NormaliserConfig(sources, HolidayCalendars.bundled(), new TradeDateClock())
                .venue(new VenueRules(T360, "360T", new SymbolMapper("SLASH"), 1).lp("BankA", BANK_A));
    }

    @Test
    void oldVenueSpotMakesThePointsLadderIndicative() {
        spot("BankA");
        clock.advance(2_500 * MS);
        RawMdEvent e = ladder("BankA", "1M").priceKind(RawMdEvent.PRICE_POINTS);
        e.addEntry(0, 0, 0, 1230, -2, 1_000_000, 0, 0).addEntry(0, 1, 0, 1250, -2, 1_000_000, 0, 0);
        normaliser.onMessage(e);
        QuoteLadder q = last();
        assertTrue(LiquidityAttrs.isIndicative(q.header().attrs()));
        assertEquals(1, normaliser.stats().indicativeForwards());

        // outright quotes are the venue's own prices: an old spot only affects the decomposition
        RawMdEvent o = ladder("BankA", "1M");
        o.addEntry(0, 0, 0, 1086180, -6, 1_000_000, 0, 0);
        normaliser.onMessage(o);
        assertFalse(LiquidityAttrs.isIndicative(last().header().attrs()));
    }

    @Test
    void spotLaddersCarryNoForwardAttributes() {
        spot("BankA");
        QuoteLadder q = last();
        assertEquals(0, q.tenorCode().length());
        assertEquals(Prices.NULL, q.spotRef());
        assertEquals(ProductType.SPOT, InstrumentKey.product(q.header().instrument()));
        assertEquals(0, normaliser.stats().forwardLadders());
    }

    @Test
    void outrightWithoutAnySpotStillGoesOutJustWithoutPoints() {
        RawMdEvent e = ladder("BankA", "2W");
        e.addEntry(0, 0, 0, 1085500, -6, 1_000_000, 0, 0);
        normaliser.onMessage(e);
        QuoteLadder q = last();
        assertEquals("2W", q.tenorCode().toString());
        assertEquals(Prices.NULL, q.spotRef());
        assertEquals(Prices.NULL, q.bidPoints());
    }

    @Test
    void brokenDateUsesTheVenuesSettlDate() {
        RawMdEvent e = ladder("BankA", "B").settlDate(20270115);
        e.addEntry(0, 0, 0, 1087000, -6, 1_000_000, 0, 0);
        normaliser.onMessage(e);
        QuoteLadder q = last();
        assertEquals(InstrumentKey.outright(EURUSD, 20270115), q.header().instrument());
        assertEquals("BROKEN", q.tenorCode().toString());
    }

    @Test
    void rollMovesTenorsToNewDatesAndForgetsYesterdaysSpot() {
        spot("BankA");
        RawMdEvent before = ladder("BankA", "1W");
        before.addEntry(0, 0, 0, 1085300, -6, 1_000_000, 0, 0);
        normaliser.onMessage(before);
        long oldKey = last().header().instrument();

        clock.set(nyNanos("2026-12-02T17:00:01")); // trade date -> 3 Dec
        RawMdEvent pts = ladder("BankA", "1W").priceKind(RawMdEvent.PRICE_POINTS);
        pts.addEntry(0, 0, 0, 280, -2, 1_000_000, 0, 0);
        normaliser.onMessage(pts);
        assertEquals(1, normaliser.stats().pointsWithoutSpot(), "yesterday's spot isn't today's");

        spot("BankA");
        RawMdEvent after = ladder("BankA", "1W");
        after.addEntry(0, 0, 0, 1085300, -6, 1_000_000, 0, 0);
        normaliser.onMessage(after);
        long newKey = last().header().instrument();
        assertEquals(dates.valueDate(EURUSD, 20261203, Tenor.parse("1W")), InstrumentKey.valueDate(newKey));
        assertTrue(InstrumentKey.valueDate(newKey) > InstrumentKey.valueDate(oldKey));
    }
}
