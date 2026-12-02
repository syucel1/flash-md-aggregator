package com.turing.md.replay;

import com.turing.md.common.SourceRegistry;
import com.turing.md.engine.EngineConfig;
import com.turing.md.engine.EngineService;
import com.turing.md.engine.EngineStats;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.Streams;
import com.turing.md.transport.inmem.InMemoryTransport;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * Runs an engine shard over an md.normalised stream in event-time mode (no wall clock) into an
 * in-memory output, and fingerprints the result. Same input must give the same fingerprint on
 * every machine and every run (ADR-002).
 */
public final class ReplayRunner {

    public record Result(long inputMessages, long outputMessages, String sha256, EngineStats stats) {
    }

    private ReplayRunner() {
    }

    public static Result run(MdTransport input, SourceRegistry sources, EngineConfig config) {
        if (config.wallClock() != null) {
            throw new IllegalArgumentException("replay must run in event time (no wall clock)");
        }
        InMemoryTransport output = new InMemoryTransport();
        // the engine reads from 'input' and writes to 'output': bridge them with a tiny composite
        MdTransport bridge = new SplitTransport(input, output);
        long in;
        try (EngineService engine = new EngineService(bridge, config, sources, StartPosition.earliest())) {
            in = engine.drain();
            String stream = Streams.aggregated(config.shardId());
            List<byte[]> frames = output.frames(stream);
            return new Result(in, frames.size(), sha256(frames), engine.shard().stats());
        }
    }

    public static String sha256(List<byte[]> frames) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (byte[] f : frames) {
                md.update((byte) (f.length >>> 24));
                md.update((byte) (f.length >>> 16));
                md.update((byte) (f.length >>> 8));
                md.update((byte) f.length);
                md.update(f);
            }
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
