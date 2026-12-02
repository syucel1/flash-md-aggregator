package com.turing.md.transport.chronicle;

import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessagePool;
import com.turing.md.transport.Framing;
import com.turing.md.transport.MdMessageHandler;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.SnapshotIndex;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;
import net.openhft.chronicle.queue.ChronicleQueue;
import net.openhft.chronicle.queue.ExcerptAppender;
import net.openhft.chronicle.queue.ExcerptTailer;
import net.openhft.chronicle.queue.RollCycles;
import net.openhft.chronicle.queue.TailerDirection;
import net.openhft.chronicle.queue.impl.single.SingleChronicleQueueBuilder;
import net.openhft.chronicle.wire.DocumentContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link MdTransport} on Chronicle Queue (ADR-001).
 *
 * <p>One queue directory per stream, plus {@code <stream>.snapidx} for the snapshot index.
 * Positions are Chronicle indices (cycle + sequence), monotonic within a queue.
 *
 * <p>Cross-host: point Chronicle Queue Enterprise replication at the same directories; readers on
 * the replica use this class unchanged (design doc 04 §3). Nothing here is Enterprise specific.
 */
public final class ChronicleTransport implements MdTransport {

    private static final Logger LOG = LoggerFactory.getLogger(ChronicleTransport.class);

    private final ChronicleConfig config;
    private final Map<String, ChronicleQueue> queues = new ConcurrentHashMap<>();

    public ChronicleTransport(ChronicleConfig config) {
        this.config = config;
    }

    ChronicleQueue queue(String stream) {
        Streams.validate(stream);
        return queues.computeIfAbsent(stream, s -> {
            LOG.info("opening queue {} in {}", s, config.baseDir());
            return SingleChronicleQueueBuilder.binary(config.baseDir().resolve(s))
                    .rollCycle(RollCycles.valueOf(config.rollCycle()))
                    .build();
        });
    }

    @Override
    public MdPublisher publisher(String stream) {
        return new Publisher(stream, queue(stream).createAppender());
    }

    @Override
    public MdSubscription subscribe(String stream, MdMessageHandler handler, StartPosition from) {
        ExcerptTailer tailer = queue(stream).createTailer();
        position(tailer, stream, from);
        return new Subscription(stream, tailer, handler);
    }

    private void position(ExcerptTailer tailer, String stream, StartPosition from) {
        if (from instanceof StartPosition.Earliest) {
            tailer.toStart();
        } else if (from instanceof StartPosition.Latest) {
            tailer.toEnd();
        } else if (from instanceof StartPosition.AtPosition p) {
            if (!tailer.moveToIndex(p.position())) {
                throw new IllegalArgumentException("position " + Long.toHexString(p.position()) + " not in " + stream);
            }
        } else {
            long snap = snapshotIndex(stream).latest();
            if (snap < 0 || !tailer.moveToIndex(snap)) {
                tailer.toStart();
            }
        }
    }

    @Override
    public SnapshotIndex snapshotIndex(String stream) {
        return new ChronicleSnapshotIndex(queue(stream + ".snapidx"));
    }

    @Override
    public void close() {
        queues.values().forEach(q -> {
            try {
                q.close();
            } catch (RuntimeException e) {
                LOG.warn("closing {}", q.file(), e);
            }
        });
        queues.clear();
    }

    private static final class Publisher implements MdPublisher {

        private final String stream;
        private final ExcerptAppender appender;
        private final BytesBinary out = new BytesBinary();
        private long last = -1;

        Publisher(String stream, ExcerptAppender appender) {
            this.stream = stream;
            this.appender = appender;
        }

        @Override
        public String stream() {
            return stream;
        }

        @Override
        public long publish(MdMessage msg) {
            try (DocumentContext dc = appender.writingDocument()) {
                Framing.write(msg, out.wrap(dc.wire().bytes()));
            }
            last = appender.lastIndexAppended();
            return last;
        }

        @Override
        public long lastPosition() {
            return last;
        }

        @Override
        public void close() {
            appender.close();
        }
    }

    private static final class Subscription implements MdSubscription {

        private final String stream;
        private final ExcerptTailer tailer;
        private final MdMessageHandler handler;
        private final MessagePool pool = new MessagePool();
        private final BytesBinary in = new BytesBinary();
        private long position = -1;
        private long skipped;

        Subscription(String stream, ExcerptTailer tailer, MdMessageHandler handler) {
            this.stream = stream;
            this.tailer = tailer;
            this.handler = handler;
        }

        @Override
        public String stream() {
            return stream;
        }

        @Override
        public int poll(int limit) {
            int n = 0;
            while (n < limit) {
                try (DocumentContext dc = tailer.readingDocument()) {
                    if (!dc.isPresent()) {
                        break;
                    }
                    if (dc.isMetaData()) {
                        continue;
                    }
                    position = dc.index();
                    MdMessage msg = Framing.read(in.wrap(dc.wire().bytes()), pool);
                    if (msg == null) {
                        skipped++;
                        continue;
                    }
                    handler.onMessage(msg, position);
                    n++;
                }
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
            tailer.close();
        }
    }

    private static final class ChronicleSnapshotIndex implements SnapshotIndex {

        private final ExcerptAppender appender;
        private final ExcerptTailer tailer;

        /** The queue itself is owned (and closed) by the transport. */
        ChronicleSnapshotIndex(ChronicleQueue queue) {
            this.appender = queue.createAppender();
            this.tailer = queue.createTailer().direction(TailerDirection.BACKWARD);
        }

        @Override
        public void record(long position) {
            try (DocumentContext dc = appender.writingDocument()) {
                dc.wire().bytes().writeLong(position);
            }
        }

        @Override
        public long latest() {
            tailer.toEnd();
            try (DocumentContext dc = tailer.readingDocument()) {
                return dc.isPresent() ? dc.wire().bytes().readLong() : -1;
            }
        }

        @Override
        public void close() {
            appender.close();
            tailer.close();
        }
    }
}
