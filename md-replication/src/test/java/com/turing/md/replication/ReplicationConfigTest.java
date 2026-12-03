package com.turing.md.replication;

import com.turing.md.common.config.ConfigException;
import com.turing.md.common.config.SimpleYaml;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReplicationConfigTest {

    private static final String YAML = String.join("\n",
            "replication:",
            "  source:",
            "    port: 9601",
            "    streams: [md.normalised, md.aggregated.s0]",
            "  sink:",
            "    host: primary",
            "    streams: [md.aggregated.s0, md.aggregated.s1]",
            "    stateDir: /var/md/repl",
            "    deadAfterMs: 3000",
            "");

    @Test
    void sourceAndSinks() {
        var root = SimpleYaml.parse(YAML);
        ReplicationSource.Settings s = ReplicationConfig.source(root);
        assertEquals(9601, s.port());
        assertEquals(2, s.streams().size());
        assertEquals(1_000_000_000L, s.heartbeatNanos());
        List<ReplicationConfig.SinkSpec> sinks = ReplicationConfig.sinks(root);
        assertEquals(2, sinks.size());
        assertEquals("primary", sinks.get(0).settings().host());
        assertEquals(9600, sinks.get(0).settings().port());
        assertEquals(3_000_000_000L, sinks.get(1).settings().deadAfterNanos());
        assertEquals(Path.of("/var/md/repl/md.aggregated.s1.pos"), sinks.get(1).positionFile());
    }

    @Test
    void missingBlocks() {
        assertThrows(ConfigException.class, () -> ReplicationConfig.source(SimpleYaml.parse("x: 1\n")));
        assertThrows(ConfigException.class, () -> ReplicationConfig.sinks(SimpleYaml.parse("replication:\n  sink:\n    streams: [a]\n")));
        assertThrows(ConfigException.class, () -> ReplicationConfig.sinks(SimpleYaml.parse(
                "replication:\n  sink:\n    host: h\n    streams: [a]\n    retryMs: 0\n")));
    }
}
