package com.turing.md.adapter.t360;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.common.time.ManualClock;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.inmem.InMemoryTransport;

import java.util.ArrayList;
import java.util.List;

/** Raw writer + "KIND symbol lp n=entries quote=ref" lines of what came out. */
final class RawCapture {

    final InMemoryTransport transport = new InMemoryTransport();
    final RawEventWriter writer = new RawEventWriter(2, transport.publisher("raw.360t"), new ManualClock(0));
    final List<String> lines = new ArrayList<>();
    final List<Long> expiries = new ArrayList<>();
    private final MdSubscription sub = transport.subscribe("raw.360t", (m, p) -> {
        if (m instanceof RawMdEvent e) {
            lines.add(e.kind() + " " + e.symbol() + " " + e.lpName() + " n=" + e.entryCount()
                    + (e.quoteRef().length() > 0 ? " quote=" + e.quoteRef() : ""));
            expiries.add(e.expiryNs());
        }
    }, StartPosition.earliest());

    List<String> drain() {
        while (sub.poll(256) > 0) {
            // more
        }
        return lines;
    }
}
