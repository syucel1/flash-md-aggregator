package com.turing.md.replay;

import com.turing.md.transport.MdMessageHandler;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.SnapshotIndex;
import com.turing.md.transport.StartPosition;

/** Reads from one transport, writes to another. Lets a replay read recorded queues without touching them. */
final class SplitTransport implements MdTransport {

    private final MdTransport reads;
    private final MdTransport writes;

    SplitTransport(MdTransport reads, MdTransport writes) {
        this.reads = reads;
        this.writes = writes;
    }

    @Override
    public MdPublisher publisher(String stream) {
        return writes.publisher(stream);
    }

    @Override
    public MdSubscription subscribe(String stream, MdMessageHandler handler, StartPosition from) {
        return reads.subscribe(stream, handler, from);
    }

    @Override
    public SnapshotIndex snapshotIndex(String stream) {
        return writes.snapshotIndex(stream);
    }

    @Override
    public void close() {
        // owned by the caller
    }
}
