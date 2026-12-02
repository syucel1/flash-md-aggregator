package com.turing.md.adapter;

import com.turing.md.common.CcyPair;
import com.turing.md.common.time.ManualClock;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RawEventWriterTest {

    @Test
    void stampsContiguousAdapterSeqAcrossEventTypes() {
        InMemoryTransport t = new InMemoryTransport();
        RawEventWriter w = new RawEventWriter(7, t.publisher("raw.sim"), new ManualClock(1));

        w.session(RawSessionEvent.Type.LOGON, "", "logged on");
        w.begin(10).kind(RawMdEvent.Kind.SNAPSHOT).symbol("EUR/USD").addEntry(0, 0, 0, 105312, -5, 1, 6, 0);
        w.publish();
        w.begin(11).kind(RawMdEvent.Kind.INCREMENTAL).symbol("EUR/USD");
        w.abandon();
        w.begin(12).kind(RawMdEvent.Kind.INCREMENTAL).symbol("EUR/USD");
        w.publish();

        List<Long> seqs = new ArrayList<>();
        t.subscribe("raw.sim", (m, p) -> {
            if (m instanceof RawMdEvent e) {
                assertEquals(7, e.venueId());
                seqs.add(e.adapterSeq());
            } else if (m instanceof RawSessionEvent s) {
                seqs.add(s.adapterSeq());
            }
        }, StartPosition.earliest()).poll(10);
        assertEquals(List.of(1L, 2L, 3L), seqs);
    }

    @Test
    void mustBeginBeforePublish() {
        RawEventWriter w = new RawEventWriter(7, new InMemoryTransport().publisher("raw.sim"), new ManualClock(1));
        assertThrows(IllegalStateException.class, w::publish);
        w.begin(1);
        assertThrows(IllegalStateException.class, () -> w.begin(2));
    }

    @Test
    void symbolMapperUsesConfigThenConventions() {
        SymbolMapper m = new SymbolMapper("SLASH").map("EURUSD.SPOT", CcyPair.parse("EURUSD"), false);
        assertEquals(CcyPair.parse("EURUSD"), m.ccyPair("EURUSD.SPOT"));
        assertEquals(CcyPair.parse("GBPUSD"), m.ccyPair("GBP/USD"));
        assertEquals("EURUSD.SPOT", m.venueSymbol(CcyPair.parse("EURUSD")));
        assertEquals("USD/JPY", m.venueSymbol(CcyPair.parse("USDJPY")));
    }
}
