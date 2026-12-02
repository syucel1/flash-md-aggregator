package com.turing.md.replay;

import com.turing.md.engine.EngineConfig;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.Streams;
import com.turing.md.transport.chronicle.ChronicleConfig;
import com.turing.md.transport.chronicle.ChronicleTransport;
import com.turing.md.transport.inmem.InMemoryTransport;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Replays a recorded md.normalised queue through an engine shard and prints the output fingerprint.
 *
 * <pre>
 *   ./gradlew :md-replay:run --args="--queues /data/md/queues --shard 0"
 *   ./gradlew :md-replay:run --args="--synthetic 42 --events 100000"     # no recording needed
 * </pre>
 *
 * Source config comes from the synthetic feed for now; the YAML config loader lands with the
 * real venues (TRNGMD-102).
 */
public final class ReplayMain {

    private ReplayMain() {
    }

    public static void main(String[] args) {
        String queues = null;
        int shard = 0;
        long seed = -1;
        int events = 100_000;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--queues":
                    queues = args[++i];
                    break;
                case "--shard":
                    shard = Integer.parseInt(args[++i]);
                    break;
                case "--synthetic":
                    seed = Long.parseLong(args[++i]);
                    break;
                case "--events":
                    events = Integer.parseInt(args[++i]);
                    break;
                default:
                    throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        EngineConfig config = new EngineConfig(shard);
        ReplayRunner.Result r;
        if (seed >= 0) {
            InMemoryTransport input = new InMemoryTransport();
            new SyntheticNormalisedFeed(seed, events).writeTo(input.publisher(Streams.NORMALISED));
            r = ReplayRunner.run(input, SyntheticNormalisedFeed.sources(), config);
        } else if (queues != null) {
            try (MdTransport input = new ChronicleTransport(ChronicleConfig.daily(Path.of(queues)))) {
                r = ReplayRunner.run(input, SyntheticNormalisedFeed.sources(), config);
            }
        } else {
            throw new IllegalArgumentException("--queues <dir> or --synthetic <seed>");
        }
        List<String> lines = new ArrayList<>();
        lines.add("input   " + r.inputMessages());
        lines.add("output  " + r.outputMessages());
        lines.add("sha256  " + r.sha256());
        lines.add("stats   " + r.stats());
        lines.forEach(System.out::println);
    }
}
