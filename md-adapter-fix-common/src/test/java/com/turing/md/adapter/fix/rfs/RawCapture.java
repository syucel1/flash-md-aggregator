package com.turing.md.adapter.fix.rfs;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.common.time.ManualClock;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.inmem.InMemoryTransport;

import java.util.ArrayList;
import java.util.List;

/** Writer on an in-memory stream plus one-line renderings of what came out. */
final class RawCapture {

    final InMemoryTransport transport = new InMemoryTransport();
    final RawEventWriter writer = new RawEventWriter(2, transport.publisher("raw.rfs"), new ManualClock(0));
    final List<String> lines = new ArrayList<>();
    final List<RawMdEvent> events = new ArrayList<>();
    private final MdSubscription sub = transport.subscribe("raw.rfs", (m, p) -> {
        if (m instanceof RawMdEvent e) {
            StringBuilder sb = new StringBuilder().append(e.kind()).append(' ').append(e.symbol()).append(' ').append(e.tenor())
                    .append(' ').append(e.lpName());
            if (e.isPoints()) {
                sb.append(" pts");
            }
            for (int i = 0; i < e.entryCount(); i++) {
                sb.append(' ').append(e.side(i) == 0 ? 'b' : 'a').append(e.sizeMantissa(i) / 1_000_000).append('m')
                        .append('@').append(e.priceMantissa(i)).append('e').append(e.priceExponent(i));
            }
            lines.add(sb.toString());
            RawMdEvent copy = new RawMdEvent();
            com.turing.md.schema.io.ByteArrayBuffer b = new com.turing.md.schema.io.ByteArrayBuffer();
            e.encode(b);
            copy.decode(b);
            events.add(copy);
        }
    }, StartPosition.earliest());

    List<String> drain() {
        while (sub.poll(256) > 0) {
            // more
        }
        return lines;
    }

    RawMdEvent last() {
        drain();
        return events.get(events.size() - 1);
    }
}
