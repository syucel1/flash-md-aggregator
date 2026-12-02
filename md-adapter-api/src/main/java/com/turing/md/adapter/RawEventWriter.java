package com.turing.md.adapter;

import com.turing.md.common.time.EpochClock;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;
import com.turing.md.transport.MdPublisher;

/**
 * Writes an adapter's events to its raw.&lt;venue&gt; stream and stamps the contiguous
 * {@code adapterSeq} the normaliser uses to detect internal gaps.
 *
 * <p>Usage (adapter I/O thread only):
 * <pre>{@code
 *   RawMdEvent e = writer.begin(tsRecv).kind(INCREMENTAL).symbol(sym);
 *   e.addEntry(...);
 *   writer.publish();
 * }</pre>
 */
public final class RawEventWriter {

    private final int venueId;
    private final MdPublisher publisher;
    private final EpochClock clock;
    private final RawMdEvent md = new RawMdEvent();
    private final RawSessionEvent session = new RawSessionEvent();
    private long adapterSeq;
    private boolean open;

    public RawEventWriter(int venueId, MdPublisher publisher, EpochClock clock) {
        this.venueId = venueId;
        this.publisher = publisher;
        this.clock = clock;
    }

    /** Starts a new market data event. {@code recieveTs} should be taken as early as possible on receipt. */
    public RawMdEvent begin(long recieveTs) {
        if (open) {
            throw new IllegalStateException("previous event not published");
        }
        open = true;
        md.reset();
        md.venueId(venueId).tsRecv(recieveTs);
        return md;
    }

    /** Publishes the event started by {@link #begin}. Returns the stream position. */
    public long publish() {
        if (!open) {
            throw new IllegalStateException("begin() first");
        }
        open = false;
        md.adapterSeq(++adapterSeq);
        return publisher.publish(md);
    }

    /** Drops the event started by {@link #begin} (e.g. decoding failed half way). Does not consume a sequence number. */
    public void abandon() {
        open = false;
    }

    public long session(RawSessionEvent.Type type, CharSequence lpName, CharSequence text) {
        session.reset();
        session.venueId(venueId).adapterSeq(++adapterSeq).tsRecv(clock.nanos()).type(type).lpName(lpName).text(text);
        return publisher.publish(session);
    }

    public long adapterSeq() {
        return adapterSeq;
    }

    public int venueId() {
        return venueId;
    }
}
