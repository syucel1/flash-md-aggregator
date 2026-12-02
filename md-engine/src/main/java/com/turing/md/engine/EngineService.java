package com.turing.md.engine;

import com.turing.md.common.SourceRegistry;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;

/**
 * Wires an {@link EngineShard} to the transport: tails md.normalised, publishes md.aggregated.sN.
 * {@link #doWork()} is the PollLoop body; it must be the only thread touching the shard.
 */
public final class EngineService implements AutoCloseable {

    private static final int BATCH = 256;

    private final EngineShard shard;
    private final MdSubscription input;

    public EngineService(MdTransport transport, EngineConfig config, SourceRegistry sources, StartPosition from) {
        String outStream = Streams.aggregated(config.shardId());
        this.shard = new EngineShard(config, sources, transport.publisher(outStream), transport.snapshotIndex(outStream));
        this.input = transport.subscribe(Streams.NORMALISED, (m, p) -> shard.onMessage(m), from);
    }

    public int doWork() {
        return input.poll(BATCH);
    }

    /** Polls until md.normalised has nothing more. For replay and tests. */
    public long drain() {
        long total = 0;
        int n;
        while ((n = input.poll(BATCH)) > 0) {
            total += n;
        }
        return total;
    }

    public EngineShard shard() {
        return shard;
    }

    @Override
    public void close() {
        input.close();
    }
}
