package com.turing.md.engine;

import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceState;
import com.turing.md.engine.book.BookView;
import com.turing.md.engine.book.DepthBook;
import com.turing.md.engine.book.LadderBook;

/** One source's book for one instrument plus the state the engine tracks about it. */
public final class SourceBook {

    private final SourceInfo source;
    private final DepthBook book = new DepthBook();
    private LadderBook ladder;
    private boolean ladderMode;
    private long instrument;
    private SourceState state = SourceState.UP;
    private byte attrs;
    private long lastUpdateNs;
    private boolean hasSnapshot;
    private boolean halted;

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

    /** The full amount ladder, created on the first QuoteLadder from this source. */
    public LadderBook ladder() {
        if (ladder == null) {
            ladder = new LadderBook();
        }
        return ladder;
    }

    /** Whether this source streams ladders (set by the first QuoteLadder) or a depth book. */
    public boolean isLadder() {
        return ladderMode;
    }

    void ladderMode(boolean on) {
        this.ladderMode = on;
    }

    /** Whichever book this source actually feeds. */
    public BookView view() {
        return ladderMode ? ladder() : book;
    }

    /** Drops all liquidity (both kinds). */
    void clearBooks() {
        book.clear();
        if (ladder != null) {
            ladder.clear();
        }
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

    /** Whether it counts towards effective sizes (EFFECTIVE profile: not stale, not halted). */
    public boolean isEffective() {
        return hasSnapshot && state == SourceState.UP && !halted;
    }

    /** Venue halted the instrument: still displayed (flagged), not effective. */
    public boolean isHalted() {
        return halted;
    }

    void halted(boolean h) {
        this.halted = h;
    }
}
