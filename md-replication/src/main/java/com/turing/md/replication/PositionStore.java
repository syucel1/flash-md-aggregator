package com.turing.md.replication;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Where a sink remembers the last source position it applied, so a restart resumes instead of
 * re-replicating (duplicates) or starting at the end (loss).
 *
 * <p>The sink saves after the local publish, so after a crash the stored position can be behind
 * what was published - at most {@code saveEvery} messages get published twice. Consumers of a
 * replica therefore see sequence numbers they've already seen, which md-client / the gateway
 * treat as a gap and resync from the next snapshot. Exactly-once needs the position inside the
 * replica stream itself; that's what Chronicle Enterprise / Aeron Archive replication give us
 * later (OQ-3).
 */
public interface PositionStore {

    /** Last applied source position, -1 if none. */
    long load();

    void save(long position);

    static PositionStore inMemory() {
        return new PositionStore() {
            private volatile long pos = -1;

            @Override
            public long load() {
                return pos;
            }

            @Override
            public void save(long position) {
                pos = position;
            }
        };
    }

    /** One small text file per stream, replaced atomically. */
    static PositionStore file(Path file) {
        return new PositionStore() {
            @Override
            public long load() {
                try {
                    if (!Files.exists(file)) {
                        return -1;
                    }
                    return Long.parseLong(Files.readString(file, StandardCharsets.US_ASCII).trim());
                } catch (IOException | NumberFormatException e) {
                    throw new IllegalStateException("unreadable replication position " + file, e);
                }
            }

            @Override
            public void save(long position) {
                Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
                try {
                    Files.createDirectories(file.toAbsolutePath().getParent());
                    Files.writeString(tmp, Long.toString(position), StandardCharsets.US_ASCII);
                    try {
                        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException e) {
                        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
                    }
                } catch (IOException e) {
                    throw new UncheckedIOException("saving replication position " + file, e);
                }
            }
        };
    }
}
