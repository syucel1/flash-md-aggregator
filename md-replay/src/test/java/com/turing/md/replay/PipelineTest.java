package com.turing.md.replay;

import com.turing.md.adapter.SymbolMapper;
import com.turing.md.common.CcyPair;
import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.TradeDateClock;
import com.turing.md.common.time.ManualClock;
import com.turing.md.engine.EngineConfig;
import com.turing.md.engine.EngineService;
import com.turing.md.normaliser.NormaliserConfig;
import com.turing.md.normaliser.NormaliserService;
import com.turing.md.normaliser.VenueRules;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookUpdate;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** raw.lseg + raw.cboefx -> normaliser -> md.normalised -> engine -> md.aggregated.s0, all in memory. */
class PipelineTest {

    @Test
    void twoVenuesEndUpInOneBook() {
        SourceRegistry sources = new SourceRegistry()
                .add(new SourceInfo(SourceIds.venueOnly(1), "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(SourceIds.venueOnly(2), "CBOEFX", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 5, 2_000));
        NormaliserConfig ncfg = new NormaliserConfig(sources, HolidayCalendars.bundled(), new TradeDateClock())
                .venue(new VenueRules(1, "LSEG", new SymbolMapper("SLASH"), 1))
                .venue(new VenueRules(2, "CBOEFX", new SymbolMapper("PLAIN"), 1));
        var start = LocalDateTime.parse("2026-12-02T10:00:00").atZone(TradeDateClock.NEW_YORK).toInstant();
        ManualClock clock = new ManualClock(start.getEpochSecond() * 1_000_000_000L);

        InMemoryTransport t = new InMemoryTransport();
        MdPublisher lseg = t.publisher(Streams.raw("LSEG"));
        MdPublisher cboe = t.publisher(Streams.raw("CBOEFX"));

        RawMdEvent e = new RawMdEvent();
        e.venueId(1).adapterSeq(1).kind(RawMdEvent.Kind.SNAPSHOT).symbol("EUR/USD").flags(EventFlags.LAST_IN_BATCH)
                .addEntry(0, 0, 0, 105312, -5, 2, 6, 0).addEntry(0, 1, 0, 105314, -5, 1, 6, 1);
        lseg.publish(e);
        e.reset();
        e.venueId(2).adapterSeq(1).kind(RawMdEvent.Kind.SNAPSHOT).symbol("EURUSD").flags(EventFlags.LAST_IN_BATCH)
                .addEntry(0, 0, 0, 105312, -5, 3, 6, 0).addEntry(0, 1, 0, 105313, -5, 5, 6, 1);
        cboe.publish(e);
        e.reset();
        e.venueId(1).adapterSeq(2).kind(RawMdEvent.Kind.INCREMENTAL).symbol("EUR/USD").flags(EventFlags.LAST_IN_BATCH)
                .addEntry(1, 0, 0, 105312, -5, 4, 6, 0);
        lseg.publish(e);

        try (NormaliserService norm = new NormaliserService(t, ncfg, List.of("LSEG", "CBOEFX"), clock, StartPosition.earliest());
             EngineService engine = new EngineService(t, new EngineConfig(0), sources, StartPosition.earliest())) {
            while (norm.doWork() > 0) {
                clock.advanceMillis(1);
            }
            engine.drain();
        }

        AggBookUpdate last = new AggBookUpdate();
        t.subscribe(Streams.aggregated(0), (m, p) -> last.copyFrom((AggBook) m), StartPosition.earliest()).poll(Integer.MAX_VALUE);
        assertEquals(InstrumentKey.spot(CcyPair.parse("EURUSD"), 20261204), last.instrument());
        assertEquals(1_053_120, last.bestBid());
        assertEquals(1_053_130, last.bestAsk());
        assertEquals(1, last.bids().levelCount(), "only the changed bid level");
        assertEquals(7_000_000, last.bids().rawQty(0), "4m LSEG + 3m CBOE");
        assertEquals(SourceIds.venueOnly(1), last.bids().cSourceId(0), "LSEG ranks first (priority)");
    }
}
