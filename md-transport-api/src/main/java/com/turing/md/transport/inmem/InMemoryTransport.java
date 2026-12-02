package com.turing.md.transport.inmem;

import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessagePool;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.transport.Framing;
import com.turing.md.transport.MdMessageHandler;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.SnapshotIndex;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Heap backed {@link MdTransport} for unit tests and the replay tool. Same framing as the Chronicle
 * implementation, so byte-for-byte comparisons between the two are meaningful.
 * Allocates a byte[] per message: fine for tests, wrong for production.
 */
public final class InMemoryTransport implements MdTransport {

    private final Map<String, InMemoryStream> streams = new ConcurrentHashMap<>();

    InMemoryStream stream(String name) {
        Streams.validate(name);
        return streams.computeIfAbsent(name, InMemoryStream::new);
    }

    /** Copy of every frame in a stream, for assertions. */
    public List<byte[]> frames(String stream) {
        InMemoryStream s = stream(stream);
        List<byte[]> out = new ArrayList<>();
        for (long i = 0; i < s.size(); i++) {
            out.add(s.get(i).clone());
        }
        return out;
    }

    public long size(String stream) {
        return stream(stream).size();
    }

    @Override
    public MdPublisher publisher(String stream) {
        return new Publisher(stream(stream));
    }

    @Override
    public MdSubscription subscribe(String stream, MdMessageHandler handler, StartPosition from) {
        InMemoryStream s = stream(stream);
        long start;
        if (from instanceof StartPosition.Earliest) {
            start = 0;
        } else if (from instanceof StartPosition.Latest) {
            start = s.size();
        } else if (from instanceof StartPosition.AtPosition p) {
            start = p.position();
        } else {
            long snap = s.latestSnapshot();
            start = snap >= 0 ? snap : 0;
        }
        return new Subscription(s, handler, start);
    }

    @Override
    public SnapshotIndex snapshotIndex(String stream) {
        InMemoryStream s = stream(stream);
        return new SnapshotIndex() {
            @Override
            public void record(long position) {
                s.recordSnapshot(position);
            }

            @Override
            public long latest() {
                return s.latestSnapshot();
            }

            @Override
            public void close() {
                // nothing to release
            }
        };
    }

    @Override
    public void close() {
        // data stays readable after close; tests often inspect it afterwards
    }

    private static final class Publisher implements MdPublisher {

        private final InMemoryStream stream;
        private final ByteArrayBuffer buffer = new ByteArrayBuffer(512);
        private long last = -1;

        Publisher(InMemoryStream stream) {
            this.stream = stream;
        }

        @Override
        public String stream() {
            return stream.name();
        }

        @Override
        public long publish(MdMessage msg) {
            buffer.clear();
            Framing.write(msg, buffer);
            last = stream.append(buffer.toByteArray());
            return last;
        }

        @Override
        public long lastPosition() {
            return last;
        }

        @Override
        public void close() {
            // nothing
        }
    }

    private static final class Subscription implements MdSubscription {

        private final InMemoryStream stream;
        private final MdMessageHandler handler;
        private final MessagePool pool = new MessagePool();
        private long next;
        private long position = -1;
        private long skipped;

        Subscription(InMemoryStream stream, MdMessageHandler handler, long start) {
            this.stream = stream;
            this.handler = handler;
            this.next = start;
        }

        @Override
        public String stream() {
            return stream.name();
        }

        @Override
        public int poll(int limit) {
            int n = 0;
            while (n < limit) {
                byte[] frame = stream.get(next);
                if (frame == null) {
                    break;
                }
                MdMessage msg = Framing.read(ByteArrayBuffer.wrap(frame), pool);
                position = next++;
                if (msg == null) {
                    skipped++;
                    continue;
                }
                handler.onMessage(msg, position);
                n++;
            }
            return n;
        }

        @Override
        public long position() {
            return position;
        }

        @Override
        public long skippedUnknown() {
            return skipped;
        }

        @Override
        public void close() {
            // nothing
        }
    }
}
