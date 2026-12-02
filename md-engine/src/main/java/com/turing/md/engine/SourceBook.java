package com.turing.md.engine;

import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceState;
import com.turing.md.engine.book.DepthBook;

/** One source's book for one instrument plus the state the engine tracks about it. */
public final class SourceBook {

    private final SourceInfo source;
    private final DepthBook book = new DepthBook();
    private long instrument;
    private SourceState state = SourceState.UP;
    private byte attrs;
    private long lastUpdateNs;
    private boolean hasSnapshot;

    SourceBook(SourceInfo source, long instrument) {
        this.source = source;
        this.instrument = instrument;
    }

    public SourceInfo source() {
        return source;
    }

    public int sourceId() {
        return source.sourceId();
    }

    public DepthBook book() {
        return book;
    }

    public long instrument() {
        return instrument;
    }

    void instrument(long key) {
        this.instrument = key;
    }

    public SourceState state() {
        return state;
    }

    void state(SourceState s) {
        this.state = s;
    }

    public byte attrs() {
        return attrs;
    }

    void attrs(byte a) {
        this.attrs = a;
    }

    /** tsRecv of the last book event from this source (staleness is measured on our clock). */
    public long lastUpdateNs() {
        return lastUpdateNs;
    }

    void touched(long tsRecv) {
        this.lastUpdateNs = tsRecv;
    }

    /** Incrementals before the first snapshot are applied but the book isn't trusted for display until one arrives. */
    public boolean hasSnapshot() {
        return hasSnapshot;
    }

    void snapshotApplied() {
        this.hasSnapshot = true;
    }

    void resetSnapshot() {
        this.hasSnapshot = false;
    }

    /** Whether this book contributes to the aggregated book at all (DISPLAY profile). */
    public boolean isDisplayable() {
        return hasSnapshot && state.isDisplayable();
    }

    /** Whether it counts towards effective sizes (EFFECTIVE profile: not stale). */
    public boolean isEffective() {
        return hasSnapshot && state == SourceState.UP;
    }
}
