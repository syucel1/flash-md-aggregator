package com.turing.md.transport.chronicle;

import java.nio.file.Path;

/**
 * @param baseDir   every stream is a sub directory: {@code <baseDir>/<stream>}. Must be local disk (NVMe),
 *                  Chronicle does not support network file systems.
 * @param rollCycle "FAST_DAILY" (default, design doc 04 §2), "FAST_HOURLY" for tests that want many cycles
 */
public record ChronicleConfig(Path baseDir, String rollCycle) {

    public ChronicleConfig {
        if (baseDir == null) {
            throw new IllegalArgumentException("baseDir required");
        }
        if (rollCycle == null || rollCycle.isBlank()) {
            rollCycle = "FAST_DAILY";
        }
    }

    public static ChronicleConfig daily(Path baseDir) {
        return new ChronicleConfig(baseDir, "FAST_DAILY");
    }
}
