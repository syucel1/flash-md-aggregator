package com.turing.md.normaliser;

import com.turing.md.common.time.EpochClock;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;

import java.util.ArrayList;
import java.util.List;

/**
 * Wires a {@link Normaliser} to the transport: tails every raw stream (round robin, one thread),
 * publishes to md.normalised. {@link #doWork()} is what the process's PollLoop calls.
 */
public final class NormaliserService implements AutoCloseable {

    private static final int BATCH = 64;

    private final Normaliser normaliser;
    private final List<MdSubscription> raw = new ArrayList<>();

    public NormaliserService(MdTransport transport, NormaliserConfig config, List<String> venueNames, EpochClock clock,
                             StartPosition rawStart) {
        this.normaliser = new Normaliser(config, transport.publisher(Streams.NORMALISED), clock);
        for (String v : venueNames) {
            raw.add(transport.subscribe(Streams.raw(v), (m, p) -> normaliser.onMessage(m), rawStart));
        }
    }

    /** One pass over all raw streams. Returns the number of raw messages processed. */
    public int doWork() {
        int work = 0;
        for (int i = 0; i < raw.size(); i++) {
            work += raw.get(i).poll(BATCH);
        }
        if (work == 0) {
            normaliser.onIdle();
        }
        return work;
    }

    public Normaliser normaliser() {
        return normaliser;
    }

    @Override
    public void close() {
        raw.forEach(MdSubscription::close);
    }
}
