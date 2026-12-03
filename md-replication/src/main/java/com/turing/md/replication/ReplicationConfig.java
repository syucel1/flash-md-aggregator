package com.turing.md.replication;

import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.ConfigNode;
import com.turing.md.transport.StartPosition;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * {@code replication:} block of the aggregator config.
 * <pre>
 * replication:
 *   source:                       # on the primary (host A)
 *     port: 9600
 *     streams: [md.normalised, md.aggregated.s0]
 *     heartbeatMs: 1000
 *   sink:                         # on a replica (host C, the algo host)
 *     host: md-primary.example
 *     port: 9600
 *     streams: [md.normalised, md.aggregated.s0]
 *     stateDir: queues/replication
 *     saveEvery: 100
 *     deadAfterMs: 5000
 *     retryMs: 200
 *     maxRetryMs: 10000
 * </pre>
 */
public final class ReplicationConfig {

    private ReplicationConfig() {
    }

    public static ReplicationSource.Settings source(ConfigNode root) {
        ConfigNode s = root.get("replication").get("source");
        if (s.isMissing()) {
            throw new ConfigException("replication.source: missing");
        }
        List<String> streams = s.require("streams").asStringList();
        if (streams.isEmpty()) {
            throw new ConfigException(s.get("streams").path() + ": no streams");
        }
        return new ReplicationSource.Settings(s.get("port").asInt(9600), new LinkedHashSet<>(streams),
                s.get("heartbeatMs").asLong(1_000) * 1_000_000L, StartPosition.earliest());
    }

    /** One sink settings per stream, plus where its position lives. */
    public record SinkSpec(ReplicationSink.Settings settings, Path positionFile) {
    }

    public static List<SinkSpec> sinks(ConfigNode root) {
        ConfigNode s = root.get("replication").get("sink");
        if (s.isMissing()) {
            throw new ConfigException("replication.sink: missing");
        }
        String host = s.require("host").asString();
        int port = s.get("port").asInt(9600);
        Path dir = Path.of(s.get("stateDir").asString("queues/replication"));
        List<SinkSpec> out = new ArrayList<>();
        for (String stream : s.require("streams").asStringList()) {
            try {
                out.add(new SinkSpec(new ReplicationSink.Settings(host, port, stream, s.get("saveEvery").asInt(100),
                        s.get("deadAfterMs").asLong(5_000) * 1_000_000L, s.get("retryMs").asLong(200) * 1_000_000L,
                        s.get("maxRetryMs").asLong(10_000) * 1_000_000L), dir.resolve(stream + ".pos")));
            } catch (IllegalArgumentException e) {
                throw new ConfigException(s.path() + ": " + e.getMessage(), e);
            }
        }
        if (out.isEmpty()) {
            throw new ConfigException(s.get("streams").path() + ": no streams");
        }
        return out;
    }
}
