package com.turing.md.transport.inmem;

import java.util.ArrayList;
import java.util.List;

/**
 * Append-only list of frames. Position = index in the list. Safe for one writer and any number
 * of reader threads (everything goes through the monitor; this is for tests and tooling, not
 * for the hot path).
 */
final class InMemoryStream {

    private final String name;
    private final List<byte[]> frames = new ArrayList<>();
    private final List<Long> snapshotPositions = new ArrayList<>();

    InMemoryStream(String name) {
        this.name = name;
    }

    String name() {
        return name;
    }

    synchronized long append(byte[] frame) {
        frames.add(frame);
        return frames.size() - 1;
    }

    synchronized byte[] get(long position) {
        return position < frames.size() ? frames.get((int) position) : null;
    }

    synchronized long size() {
        return frames.size();
    }

    synchronized void recordSnapshot(long position) {
        snapshotPositions.add(position);
    }

    synchronized long latestSnapshot() {
        return snapshotPositions.isEmpty() ? -1 : snapshotPositions.get(snapshotPositions.size() - 1);
    }
}
