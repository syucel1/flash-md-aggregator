package com.turing.md.normaliser;

import com.turing.md.adapter.SymbolMapper;
import com.turing.md.common.BookAction;
import com.turing.md.common.CcyPair;
import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.SourceState;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.time.ManualClock;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessagePool;
import com.turing.md.schema.control.TradeDateRoll;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.Heartbeat;
import com.turing.md.schema.normalised.QuoteCancel;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;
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

class NormaliserTest {

    private static final int LSEG = 1;
    private static final int T360 = 2;
    private static final int BANK_A = SourceIds.of(T360, 1);

    private final InMemoryTransport transport = new InMemoryTransport();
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
                .add(new SourceInfo(SourceIds.venueOnly(LSEG), "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(SourceIds.venueOnly(T360), "360T", 0, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000))
                .add(new SourceInfo(BANK_A, "360T:BankA", 7, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000));
        NormaliserConfig cfg = new NormaliserConfig(sources, HolidayCalendars.bundled(), new TradeDateClock())
                .venue(new VenueRules(LSEG, "LSEG", new SymbolMapper("SLASH"), 1))
                .venue(new VenueRules(T360, "360T", new SymbolMapper("PLAIN"), 1_000_000).lp("BankA", BANK_A))
                .heartbeatIntervalMillis(100);
        clock = new ManualClock(nyNanos("2026-12-02T10:00:00"));
        normaliser = new Normaliser(cfg, transport.publisher(Streams.NORMALISED), clock);
    }

    private RawMdEvent raw(int venue, RawMdEvent.Kind kind, String symbol) {
        RawMdEvent e = new RawMdEvent();
        e.venueId(venue).adapterSeq(++adapterSeq).venueSeq(adapterSeq).tsRecv(clock.nanos()).kind(kind).symbol(symbol)
                .flags(EventFlags.LAST_IN_BATCH);
        return e;
    }

    private List<MdMessage> published() {
        List<MdMessage> out = new ArrayList<>();
        transport.subscribe(Streams.NORMALISED, (m, p) -> {
            MdMessage copy = MessagePool.newInstance(m.typeId());
            ByteArrayBuffer b = new ByteArrayBuffer();
            m.encode(b);
            copy.decode(b);
            out.add(copy);
        }, StartPosition.earliest()).poll(Integer.MAX_VALUE);
        return out;
    }

    private <T> List<T> only(Class<T> type) {
        List<T> out = new ArrayList<>();
        for (MdMessage m : published()) {
            if (type.isInstance(m)) {
                out.add(type.cast(m));
            }
        }
        return out;
    }

    @Test
    void snapshotIsScaledKeyedOnSpotDateAndEnriched() {
        RawMdEvent e = raw(LSEG, RawMdEvent.Kind.SNAPSHOT, "EUR/USD");
        e.addEntry(0, 0, 0, 105312, -5, 2_000_000, 0, 0)     // 1.05312 x 2m
         .addEntry(0, 1, 0, 1053130, -6, 15, 5, 1)          // 1.053130 x 1.5m (as 15e5)
         .addEntry(0, 0, 0, 105311, -5, 0, 0, 2);           // zero size -> dropped
        normaliser.onMessage(e);

        BookSnapshot s = only(BookSnapshot.class).get(0);
        assertEquals(InstrumentKey.spot(CcyPair.parse("EURUSD"), 20261204), s.header().instrument(), "trade 2 Dec -> spot 4 Dec");
        assertEquals(SourceIds.venueOnly(LSEG), s.header().sourceId());
        assertEquals(1, s.bids().count());
        assertEquals(1_053_120, s.bids().price(0));
        assertEquals(2_000_000, s.bids().qty(0));
        assertEquals(1_053_130, s.asks().price(0));
        assertEquals(1_500_000, s.asks().qty(0));
        assertTrue(LiquidityAttrs.isSweepable(s.header().attrs()));
        assertTrue(s.header().hasFlag(EventFlags.LAST_IN_BATCH));
        assertEquals(1, normaliser.stats().badEntries());
    }

    @Test
    void incrementalBecomesDeltasWithLastInBatchOnTheLastOne() {
        RawMdEvent e = raw(LSEG, RawMdEvent.Kind.INCREMENTAL, "EUR/USD");
        e.addEntry(1, 0, 0, 105312, -5, 3_000_000, 0, 0)
         .addEntry(2, 1, 0, 105314, -5, 0, 0, 1)
         .addEntry(0, 1, 0, 105315, -5, 1_000_000, 0, 2);
        normaliser.onMessage(e);
        List<BookDelta> d = only(BookDelta.class);
        assertEquals(3, d.size());
        assertEquals(BookAction.CHANGE, d.get(0).action());
        assertEquals(Side.BID, d.get(0).side());
        assertEquals(1_053_120, d.get(0).entryId(), "MBP: entry id is the scaled price");
        assertEquals(BookAction.DELETE, d.get(1).action());
        assertEquals(0, d.get(1).qty());
        assertFalse(d.get(0).header().hasFlag(EventFlags.LAST_IN_BATCH));
        assertFalse(d.get(1).header().hasFlag(EventFlags.LAST_IN_BATCH));
        assertTrue(d.get(2).header().hasFlag(EventFlags.LAST_IN_BATCH));
    }

    @Test
    void lpStreamsMapToTheirOwnSourceAndVenueSizeUnits() {
        RawMdEvent e = raw(T360, RawMdEvent.Kind.SNAPSHOT, "GBPUSD").lpName("BankA");
        e.addEntry(0, 0, 0, 127450, -5, 5, 0, 0);   // 5 (millions on this venue)
        normaliser.onMessage(e);
        BookSnapshot s = only(BookSnapshot.class).get(0);
        assertEquals(BANK_A, s.header().sourceId());
        assertEquals(5_000_000, s.bids().qty(0));
        assertTrue(LiquidityAttrs.isFullAmount(s.header().attrs()));
        assertFalse(LiquidityAttrs.isFirm(s.header().attrs()));

        normaliser.onMessage(raw(T360, RawMdEvent.Kind.SNAPSHOT, "GBPUSD").lpName("BankZ"));
        assertEquals(1, normaliser.stats().unknownSource());
    }

    @Test
    void streamedLadderBecomesQuoteLadderSortedBySize() {
        RawMdEvent e = raw(T360, RawMdEvent.Kind.QUOTE, "GBPUSD").lpName("BankA").quoteRef("Q-77").expiryNs(clock.nanos() + 500_000_000L);
        e.addEntry(0, 1, 0, 127470, -5, 10, 0, 0)   // 10m @ 1.27470
         .addEntry(0, 1, 0, 127460, -5, 1, 0, 1)    //  1m @ 1.27460
         .addEntry(0, 0, 0, 127440, -5, 5, 0, 2)    //  5m bid
         .addEntry(0, 1, 0, 127465, -5, 5, 0, 3);   //  5m @ 1.27465
        normaliser.onMessage(e);
        QuoteLadder q = only(QuoteLadder.class).get(0);
        assertEquals(BANK_A, q.header().sourceId());
        assertEquals(Normaliser.quoteIdOf("Q-77"), q.quoteId());
        assertEquals(clock.nanos() + 500_000_000L, q.expiryNs());
        assertEquals(3, q.asks().count());
        assertEquals(1_000_000, q.asks().size(0));
        assertEquals(1_274_600, q.asks().price(0));
        assertEquals(10_000_000, q.asks().size(2));
        assertEquals(1, q.bids().count());
        assertTrue(LiquidityAttrs.isFullAmount(q.header().attrs()));
        assertEquals(1, normaliser.stats().ladders());
    }

    @Test
    void emptyLadderMeansTheLpPulledItsPrices() {
        normaliser.onMessage(raw(T360, RawMdEvent.Kind.QUOTE, "GBPUSD").lpName("BankA").quoteRef("Q-78"));
        QuoteCancel c = only(QuoteCancel.class).get(0);
        assertEquals(QuoteCancel.REASON_EMPTY_LADDER, c.reason());
        assertEquals(BANK_A, c.header().sourceId());
    }

    @Test
    void sessionEventsBecomeSourceStatus() {
        RawSessionEvent s = new RawSessionEvent();
        for (RawSessionEvent.Type t : new RawSessionEvent.Type[] {RawSessionEvent.Type.LOGON, RawSessionEvent.Type.GAP_DETECTED,
            RawSessionEvent.Type.RECOVERED, RawSessionEvent.Type.LOGOUT}) {
            s.reset();
            s.venueId(LSEG).adapterSeq(++adapterSeq).tsRecv(clock.nanos()).type(t).text(t.name());
            normaliser.onMessage(s);
        }
        List<SourceStatus> st = only(SourceStatus.class);
        assertEquals(4, st.size());
        assertEquals(SourceState.UP, st.get(0).state());
        assertEquals(SourceState.RECOVERING, st.get(1).state());
        assertEquals(SourceState.UP, st.get(2).state());
        assertEquals(SourceState.DOWN, st.get(3).state());
        assertEquals(InstrumentKey.NONE, st.get(1).header().instrument());
    }

    @Test
    void adapterSequenceGapMarksTheVenueRecovering() {
        normaliser.onMessage(raw(LSEG, RawMdEvent.Kind.INCREMENTAL, "EUR/USD").addEntry(0, 0, 0, 105312, -5, 1, 6, 0));
        adapterSeq += 3; // lost three raw events
        normaliser.onMessage(raw(LSEG, RawMdEvent.Kind.INCREMENTAL, "EUR/USD").addEntry(0, 0, 0, 105311, -5, 1, 6, 0));
        assertEquals(1, normaliser.stats().adapterGaps());
        List<SourceStatus> st = only(SourceStatus.class);
        assertEquals(1, st.size());
        assertEquals(SourceState.RECOVERING, st.get(0).state());
    }

    @Test
    void unknownSymbolsAreCountedNotFatal() {
        normaliser.onMessage(raw(LSEG, RawMdEvent.Kind.SNAPSHOT, "XAU/USD"));
        assertEquals(1, normaliser.stats().unknownSymbol());
        assertEquals(0, only(BookSnapshot.class).size());
    }

    @Test
    void venueSettlementDateMismatchIsFlagged() {
        RawMdEvent e = raw(LSEG, RawMdEvent.Kind.SNAPSHOT, "EUR/USD").settlDate(20261207);
        e.addEntry(0, 0, 0, 105312, -5, 1, 6, 0);
        normaliser.onMessage(e);
        assertEquals(1, normaliser.stats().valueDateMismatch());
        assertTrue(only(BookSnapshot.class).get(0).header().hasFlag(EventFlags.VALUE_DATE_MISMATCH));
    }

    @Test
    void heartbeatsAndTradeDateRoll() {
        normaliser.onIdle();
        clock.advanceMillis(50);
        normaliser.onIdle();
        clock.advanceMillis(60);
        normaliser.onIdle();
        assertEquals(2, only(Heartbeat.class).size(), "every 100ms");

        clock.set(nyNanos("2026-12-02T17:00:00.001"));
        normaliser.onIdle();
        List<TradeDateRoll> rolls = only(TradeDateRoll.class);
        assertEquals(1, rolls.size());
        assertEquals(20261202, rolls.get(0).previousTradeDate());
        assertEquals(20261203, rolls.get(0).tradeDate());

        RawMdEvent e = raw(LSEG, RawMdEvent.Kind.SNAPSHOT, "EUR/USD");
        e.addEntry(0, 0, 0, 105312, -5, 1, 6, 0);
        normaliser.onMessage(e);
        assertEquals(InstrumentKey.spot(CcyPair.parse("EURUSD"), 20261207), only(BookSnapshot.class).get(0).header().instrument(),
                "after the roll spot is 7 Dec");
    }
}
