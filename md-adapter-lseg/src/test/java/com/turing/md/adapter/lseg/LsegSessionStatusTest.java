package com.turing.md.adapter.lseg;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.adapter.fix.view.TagValueMessage;
import com.turing.md.common.InstrumentState;
import com.turing.md.common.time.ManualClock;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LsegSessionStatusTest {

    private final InMemoryTransport transport = new InMemoryTransport();
    private final RawEventWriter writer = new RawEventWriter(1, transport.publisher("raw.lseg"), new ManualClock(0));
    private final List<String> seen = new ArrayList<>();
    private final MdSubscription sub = transport.subscribe("raw.lseg", (m, p) -> {
        if (m instanceof RawMdEvent e && e.kind() == RawMdEvent.Kind.SECURITY_STATUS) {
            seen.add(e.symbol() + "=" + InstrumentState.fromCode(e.statusCode()));
        }
    }, StartPosition.earliest());

    private static Set<String> books() {
        return new LinkedHashSet<>(List.of("EUR/USD", "USD/JPY"));
    }

    @Test
    void haltFansOutToEverySubscribedBook() {
        LsegSessionStatus s = new LsegSessionStatus(writer);
        assertNull(s.lastState());
        int n = s.onTradingSessionStatus(TagValueMessage.parse("35=h|34=9|336=FX|340=1|"), books(), 5);
        sub.poll(100);
        assertEquals(2, n);
        assertEquals(List.of("EUR/USD=HALTED", "USD/JPY=HALTED"), seen);
        assertEquals(InstrumentState.HALTED, s.lastState());
        assertEquals("FX", s.lastSessionId());

        s.onTradingSessionStatus(TagValueMessage.parse("35=h|34=10|336=FX|340=2|"), books(), 6);
        sub.poll(100);
        assertEquals("USD/JPY=OPEN", seen.get(3));
    }

    @Test
    void preOpenIsNotFirmAndUnknownStatusesAreIgnored() {
        assertEquals(InstrumentState.HALTED, LsegSessionStatus.map(4));
        assertEquals(InstrumentState.CLOSED, LsegSessionStatus.map(3));
        assertNull(LsegSessionStatus.map(6));
        LsegSessionStatus s = new LsegSessionStatus(writer);
        assertEquals(0, s.onTradingSessionStatus(TagValueMessage.parse("35=h|340=6|"), books(), 1));
        assertEquals(0, s.onTradingSessionStatus(TagValueMessage.parse("35=h|336=FX|"), books(), 1));
    }
}
