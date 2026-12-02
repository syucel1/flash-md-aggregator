package com.turing.md.schema.aggregated;

import com.turing.md.common.Prices;
import com.turing.md.common.Side;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * Consumer side copy of aggregated books, rebuilt from md.aggregated snapshots and updates.
 * Used by the GUI gateway and tooling (md-client gets its own allocation free variant later).
 *
 * <p>Gap handling: updates carry a contiguous per-shard sequence. If one is missing the mirror
 * marks itself out of sync and ignores updates until the next snapshot of each instrument
 * (snapshots come every snapshotIntervalMs, design doc 04 §4).
 */
public final class AggBookMirror {

    /** One level with its composition. Immutable once built. */
    public static final class Level {
        private final long price;
        private final long raw;
        private final long effective;
        private final long sweepable;
        private final long firm;
        private final int[] source;
        private final long[] qty;
        private final long[] effQty;
        private final byte[] attrs;
        private final long[] lastUpdateNs;

        Level(AggSide s, int i) {
            price = s.price(i);
            raw = s.rawQty(i);
            effective = s.effectiveQty(i);
            sweepable = s.sweepableQty(i);
            firm = s.firmQty(i);
            int n = s.contribCount(i);
            source = new int[n];
            qty = new long[n];
            effQty = new long[n];
            attrs = new byte[n];
            lastUpdateNs = new long[n];
            for (int k = 0; k < n; k++) {
                int c = s.contribStart(i) + k;
                source[k] = s.cSourceId(c);
                qty[k] = s.cQty(c);
                effQty[k] = s.cEffQty(c);
                attrs[k] = s.cAttrs(c);
                lastUpdateNs[k] = s.cLastUpdateNs(c);
            }
        }

        public long price() {
            return price;
        }

        public long raw() {
            return raw;
        }

        public long effective() {
            return effective;
        }

        public long sweepable() {
            return sweepable;
        }

        public long firm() {
            return firm;
        }

        public int contributions() {
            return source.length;
        }

        public int sourceId(int k) {
            return source[k];
        }

        public long qty(int k) {
            return qty[k];
        }

        public long effQty(int k) {
            return effQty[k];
        }

        public byte attrs(int k) {
            return attrs[k];
        }

        public long lastUpdateNs(int k) {
            return lastUpdateNs[k];
        }
    }

    /** Mirror of one instrument's aggregated book. */
    public static final class Book {
        private final long instrument;
        private final TreeMap<Long, Level> bids = new TreeMap<>(Comparator.reverseOrder());
        private final TreeMap<Long, Level> asks = new TreeMap<>();
        private int flags;
        private long tsAgg;
        private long version;
        private boolean synced;

        Book(long instrument) {
            this.instrument = instrument;
        }

        public long instrument() {
            return instrument;
        }

        /** Levels best first. */
        public Collection<Level> levels(Side side) {
            return Collections.unmodifiableCollection((side == Side.BID ? bids : asks).values());
        }

        public Level level(Side side, long price) {
            return (side == Side.BID ? bids : asks).get(price);
        }

        public long best(Side side) {
            TreeMap<Long, Level> m = side == Side.BID ? bids : asks;
            return m.isEmpty() ? Prices.NULL : m.firstKey();
        }

        public int flags() {
            return flags;
        }

        public long tsAgg() {
            return tsAgg;
        }

        /** Bumped on every applied message; cheap change detection for conflating consumers. */
        public long version() {
            return version;
        }

        public boolean isSynced() {
            return synced;
        }
    }

    private final Map<Long, Book> books = new HashMap<>();
    private final Map<Integer, Long> lastSeqByShard = new HashMap<>();
    private long gaps;
    private long ignoredWhileOutOfSync;
    private boolean inSync;

    /** Applies one message. Returns the book it touched, or null if it was ignored (out of sync). */
    public Book apply(AggBook msg) {
        boolean snapshot = msg instanceof AggBookSnapshot;
        Long last = lastSeqByShard.put(msg.shardId(), msg.shardSeq());
        if (last == null) {
            // joined at the stream's start or at a snapshot cycle: later new books are complete
            inSync = snapshot || msg.shardSeq() == 1;
        } else if (msg.shardSeq() != last + 1) {
            gaps++;
            inSync = false;
            for (Book b : books.values()) {
                b.synced = false;
            }
        }
        Book b = books.get(msg.instrument());
        if (b == null) {
            b = new Book(msg.instrument());
            // the engine announces a new instrument with an update; complete if we've been in sync
            b.synced = inSync;
            books.put(msg.instrument(), b);
        }
        if (!snapshot && !b.synced && last != null) {
            ignoredWhileOutOfSync++;
            return null;
        }
        if (snapshot) {
            b.bids.clear();
            b.asks.clear();
            b.synced = true;
        } else if (last == null && !inSync) {
            // first message we ever see is a mid-stream update: accept it but we only have part of the book
            b.synced = false;
        }
        applySide(msg.bids(), b.bids);
        applySide(msg.asks(), b.asks);
        b.flags = msg.flags();
        b.tsAgg = msg.tsAgg();
        b.version++;
        return b;
    }

    private static void applySide(AggSide side, TreeMap<Long, Level> into) {
        for (int i = 0; i < side.levelCount(); i++) {
            if (side.rawQty(i) == 0 && side.contribCount(i) == 0) {
                into.remove(side.price(i));
            } else {
                into.put(side.price(i), new Level(side, i));
            }
        }
    }

    public Book book(long instrument) {
        return books.get(instrument);
    }

    public Collection<Book> books() {
        return Collections.unmodifiableCollection(books.values());
    }

    public long gaps() {
        return gaps;
    }

    public long ignoredWhileOutOfSync() {
        return ignoredWhileOutOfSync;
    }
}
