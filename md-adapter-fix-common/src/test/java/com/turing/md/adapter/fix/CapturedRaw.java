package com.turing.md.adapter.fix;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.common.time.ManualClock;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.inmem.InMemoryTransport;

import java.util.ArrayList;
import java.util.List;

/** Raw writer on an in-memory stream plus copies of whatever got published, for decoder tests. */
final class CapturedRaw {

    record Entry(int action, int side, long entryId, double px, double size, int position) {
    }

    record Event(RawMdEvent.Kind kind, String symbol, String lp, String tenor, String quoteRef, long venueSeq,
                 long expiryNs, int statusCode, int flags, int settlDate, List<Entry> entries) {
    }

    record Session(RawSessionEvent.Type type, String text) {
    }

    final ManualClock clock = new ManualClock(1_000_000_000L);
    final InMemoryTransport transport = new InMemoryTransport();
    final RawEventWriter writer = new RawEventWriter(7, transport.publisher("raw.test"), clock);
    final List<Event> events = new ArrayList<>();
    final List<Session> sessions = new ArrayList<>();
    final List<String> snapshotRequests = new ArrayList<>();
    private final MdSubscription sub;

    CapturedRaw() {
        sub = transport.subscribe("raw.test", (m, pos) -> {
            if (m instanceof RawMdEvent e) {
                List<Entry> es = new ArrayList<>();
                for (int i = 0; i < e.entryCount(); i++) {
                    es.add(new Entry(e.action(i), e.side(i), e.entryId(i),
                            e.priceMantissa(i) * Math.pow(10, e.priceExponent(i)),
                            e.sizeMantissa(i) * Math.pow(10, e.sizeExponent(i)), e.position(i)));
                }
                events.add(new Event(e.kind(), e.symbol().toString(), e.lpName().toString(), e.tenor().toString(),
                        e.quoteRef().toString(), e.venueSeq(), e.expiryNs(), e.statusCode(), e.flags(), e.settlDate(), es));
            } else if (m instanceof RawSessionEvent s) {
                sessions.add(new Session(s.type(), s.text().toString()));
            }
        }, StartPosition.earliest());
    }

    BookDecoder decoder(BookDecoder.Options options) {
        return new BookDecoder(writer, snapshotRequests::add, options);
    }

    CapturedRaw drain() {
        while (sub.poll(256) > 0) {
            // keep going
        }
        return this;
    }

    Event last() {
        drain();
        return events.get(events.size() - 1);
    }
}
