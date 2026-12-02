package com.turing.md.client;

import com.turing.md.common.CcyPair;
import com.turing.md.common.EntryKind;
import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.ValueDateCalculator;
import com.turing.md.common.forward.ForwardCurve;
import com.turing.md.common.time.ManualClock;
import com.turing.md.engine.EngineConfig;
import com.turing.md.engine.EngineShard;
import com.turing.md.engine.view.SizeBands;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.Header;
import com.turing.md.schema.aggregated.AggBookUpdate;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.Heartbeat;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** md-client over a real engine shard writing md.aggregated.s0 into the in-memory transport. */
class MdClientTest {

    private static final int EURUSD = CcyPair.parse("EURUSD");
    private static final int LSEG = SourceIds.venueOnly(1);
    private static final int BANK_A = SourceIds.of(2, 7);
    private static final long M = 1_000_000;
    private static final long MS = 1_000_000L;
    private static final long SPOT = InstrumentKey.spot(EURUSD, 20261204);
    private static final long ONE_M = InstrumentKey.outright(EURUSD,
            new ValueDateCalculator(HolidayCalendars.bundled()).valueDate(EURUSD, 20261202, Tenor.parse("1M")));

    private final InMemoryTransport transport = new InMemoryTransport();
    private final EngineShard shard;
    private long time = InstrumentResolverTest.ny("2026-12-02T10:00:00");

    MdClientTest() {
        SourceRegistry sources = new SourceRegistry()
                .add(new SourceInfo(LSEG, "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(BANK_A, "360T:BankA", 7, LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, 5, 2_000));
        EngineConfig cfg = new EngineConfig(0).snapshotIntervalMillis(500).sizeBands(new SizeBands().fallback(M, 5 * M));
        shard = new EngineShard(cfg, sources, transport.publisher(Streams.aggregated(0)), transport.snapshotIndex(Streams.aggregated(0)));
    }

    private void header(Header h, int source, long instrument, byte attrs) {
        time += MS;
        h.venueId(SourceIds.venueId(source)).sourceId(source).instrument(instrument).tsRecv(time).tsNorm(time).attrs(attrs)
                .flags(EventFlags.LAST_IN_BATCH);
    }

    private void spot(long bid, long ask) {
        BookSnapshot s = new BookSnapshot();
        header(s.header(), LSEG, SPOT, LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL));
        s.bids().addLevel(bid, 2 * M);
        s.asks().addLevel(ask, 3 * M);
        shard.onMessage(s);
    }

    private void oneMonth(long bid, long ask) {
        QuoteLadder q = new QuoteLadder();
        header(q.header(), BANK_A, ONE_M, LiquidityAttrs.of(LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, EntryKind.QUOTE));
        q.quoteId(1).tenorCode("1M");
        q.bids().add(M, bid).add(5 * M, bid - 20);
        q.asks().add(M, ask).add(5 * M, ask + 20);
        shard.onMessage(q);
    }

    private void heartbeat(long millis) {
        time += millis * MS;
        Heartbeat hb = new Heartbeat();
        hb.header().tsNorm(time).flags(EventFlags.LAST_IN_BATCH);
        shard.onMessage(hb);
    }

    private static void drain(MdClient c) {
        while (c.poll() > 0) {
            // more
        }
    }

    @Test
    void booksLabelsViewsAndTheImpliedCurve() {
        List<String> seen = new ArrayList<>();
        List<Long> viewSizes = new ArrayList<>();
        MdClient c = MdClient.builder().transport(transport)
                .instruments(InstrumentSelector.spot("EURUSD"), InstrumentSelector.outright("EURUSD", "1M"))
                .onBook((key, label, book) -> seen.add(label + " " + book.best(Side.BID) + "/" + book.best(Side.ASK)))
                .onView((key, v) -> viewSizes.add(v.bandSize(v.bandCount() - 1)))
                .build().start(StartPosition.earliest());

        spot(1_085_000, 1_085_050);
        oneMonth(1_086_230, 1_086_300);
        drain(c);
        assertEquals(List.of("SP 1085000/1085050", "1M 1086230/1086300"), seen);
        assertTrue(viewSizes.size() >= 2);
        assertEquals(5 * M, viewSizes.get(0).longValue());

        ForwardCurve curve = c.curve(EURUSD);
        assertNotNull(curve);
        ForwardCurve.Quote q = curve.quote(InstrumentKey.valueDate(ONE_M));
        assertEquals(1_230, q.bidPoints());
        assertEquals(1_250, q.askPoints());

        // spot moves, the 1M ladder doesn't: the implied points move
        spot(1_085_010, 1_085_060);
        drain(c);
        assertEquals(1_220, c.curve(EURUSD).quote(InstrumentKey.valueDate(ONE_M)).bidPoints());

        // reading at any time
        AggBookView book = c.book(ONE_M);
        assertEquals(1_086_230, book.best(Side.BID));
        assertEquals("1M", c.label(ONE_M));
        ViewsView v = c.views(SPOT);
        assertNotNull(v);
        int band = v.band(M);
        assertEquals(1_085_060, v.sweepVwap(Side.ASK, band));
        assertEquals(-1, v.band(3 * M));
        assertTrue(c.stats().books() >= 3);
    }

    @Test
    void unselectedInstrumentsAreNeverDelivered() {
        List<Long> keys = new ArrayList<>();
        MdClient c = MdClient.builder().transport(transport).instruments(InstrumentSelector.spot("EURUSD"))
                .onBook((key, label, book) -> keys.add(key)).build().start(StartPosition.earliest());
        spot(1_085_000, 1_085_050);
        oneMonth(1_086_230, 1_086_300);
        drain(c);
        assertEquals(List.of(SPOT), keys);
        assertNull(c.book(ONE_M));
        assertEquals(0, c.stats().gaps(), "skipping the 1M book is not a gap");
    }

    @Test
    void lateJoinerBootstrapsFromTheLatestSnapshot() {
        spot(1_085_000, 1_085_050);
        oneMonth(1_086_230, 1_086_300);
        heartbeat(600); // snapshot cycle
        spot(1_085_010, 1_085_060);
        List<String> seen = new ArrayList<>();
        MdClient c = MdClient.builder().transport(transport).instruments(InstrumentSelector.allOf("EURUSD"))
                .onBook((key, label, book) -> seen.add(label + (book.isSynced() ? "" : "?"))).build()
                .start(StartPosition.atLatestSnapshot());
        drain(c);
        assertEquals(List.of("SP", "1M", "SP"), seen, "snapshots of both books, then the later spot update");
        assertEquals(1_085_010, c.book(SPOT).best(Side.BID));
    }

    @Test
    void gapThenResyncOnTheNextSnapshot() {
        List<Long> resynced = new ArrayList<>();
        MdClient c = MdClient.builder().transport(transport).instruments(InstrumentSelector.any())
                .onResync(resynced::add).build().start(StartPosition.earliest());
        spot(1_085_000, 1_085_050);
        drain(c);
        // something lost a message: an update with a sequence far ahead (as after a replication hiccup)
        AggBookUpdate bogus = new AggBookUpdate();
        bogus.reset();
        bogus.shardId(0).shardSeq(1_000).instrument(SPOT).tsAgg(time);
        transport.publisher(Streams.aggregated(0)).publish(bogus);
        spot(1_085_020, 1_085_070); // engine's own next seq: also a gap from 1000's point of view
        drain(c);
        assertEquals(1_085_000, c.book(SPOT).best(Side.BID), "updates ignored while out of sync");
        heartbeat(600);
        drain(c);
        assertEquals(List.of(SPOT), resynced);
        assertEquals(1_085_020, c.book(SPOT).best(Side.BID));
        assertTrue(c.stats().gaps() >= 1);
    }

    @Test
    void conflationDeliversTheLatestAtMostOncePerInterval() {
        ManualClock clock = new ManualClock(0);
        List<Long> bids = new ArrayList<>();
        MdClient c = MdClient.builder().transport(transport).instruments(InstrumentSelector.spot("EURUSD"))
                .conflate(Duration.ofMillis(200)).clock(clock)
                .onBook((key, label, book) -> bids.add(book.best(Side.BID))).build().start(StartPosition.earliest());
        for (int i = 0; i < 10; i++) {
            spot(1_085_000 + i, 1_085_050 + i);
        }
        drain(c);
        assertEquals(List.of(1_085_009L), bids, "ten changes, one callback with the last state");
        spot(1_085_100, 1_085_150);
        clock.advanceMillis(100);
        drain(c);
        assertEquals(1, bids.size(), "inside the interval");
        clock.advanceMillis(100);
        c.poll();
        assertEquals(List.of(1_085_009L, 1_085_100L), bids);
        assertTrue(c.stats().conflated() > 0);
    }

    @Test
    void rollAt5pmNewYorkMovesTheTenor() {
        List<Integer> rolls = new ArrayList<>();
        MdClient c = MdClient.builder().transport(transport).instruments(InstrumentSelector.outright("EURUSD", "1M"))
                .onTradeDate(rolls::add).build().start(StartPosition.earliest());
        oneMonth(1_086_230, 1_086_300);
        drain(c);
        assertNotNull(c.book(ONE_M));
        time = InstrumentResolverTest.ny("2026-12-02T17:00:05");
        heartbeat(1);
        spot(1_085_000, 1_085_050);
        drain(c);
        assertEquals(List.of(20261203), rolls);
        assertEquals(20261203, c.tradeDate());
        assertNull(c.book(ONE_M), "yesterday's 1M date isn't today's 1M: dropped from the mirror");
    }

    @Test
    void builderChecks() {
        assertThrows(IllegalStateException.class, () -> MdClient.builder().instruments(InstrumentSelector.any()).build());
        assertThrows(IllegalStateException.class, () -> MdClient.builder().transport(transport).build());
        assertThrows(IllegalArgumentException.class, () -> MdClient.builder().shards());
        MdClient c = MdClient.builder().transport(transport).instruments(InstrumentSelector.any()).build();
        c.start(StartPosition.earliest());
        assertThrows(IllegalStateException.class, () -> c.start(StartPosition.earliest()));
        c.close();
    }
}
