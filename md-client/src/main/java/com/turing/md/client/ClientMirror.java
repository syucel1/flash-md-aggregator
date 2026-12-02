package com.turing.md.client;

import com.turing.md.common.collections.Long2ObjectHashMap;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.FilterProfile;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.LongPredicate;

/**
 * Books of every instrument the client follows, plus gap handling per shard (design doc 04 §6.1):
 * a missing shardSeq puts every book of <em>that</em> shard out of sync - updates are ignored -
 * until its next snapshot, at which point the book is resynced and the caller told about it.
 *
 * <p>The engine announces a new instrument with an update, not a snapshot. Such a book is complete
 * if we have followed the shard without a gap from the stream's start or a snapshot cycle;
 * otherwise (joined mid-stream, or after a gap) it waits for its snapshot like the rest.
 */
final class ClientMirror {

    /** What applying one message did. */
    enum Outcome {
        /** applied, book in sync */
        APPLIED,
        /** a snapshot brought an out-of-sync book back */
        RESYNCED,
        /** ignored: book waiting for a snapshot */
        IGNORED,
        /** not one of the client's instruments (sequence still tracked) */
        NOT_WANTED
    }

    private final FilterProfile profile;
    private final Long2ObjectHashMap<ClientBook> books = new Long2ObjectHashMap<>(64);
    private final Map<Integer, Long> lastSeq = new HashMap<>();
    private final Map<Integer, Boolean> shardInSync = new HashMap<>();
    private long gaps;
    private long ignored;
    private ClientBook lastBook;

    ClientMirror(FilterProfile profile) {
        this.profile = profile;
    }

    /**
     * @param wanted false for instruments the client doesn't follow: only the shard sequence is
     *               tracked (skipping them must not look like a gap)
     */
    Outcome apply(AggBook msg, boolean wanted) {
        int shard = msg.shardId();
        boolean snapshot = msg instanceof AggBookSnapshot;
        Long last = lastSeq.put(shard, msg.shardSeq());
        if (last == null) {
            // in sync from the start if we joined at the stream's beginning or at a snapshot cycle:
            // then every book that shows up later via an update is new on the engine, and complete
            shardInSync.put(shard, snapshot || msg.shardSeq() == 1);
        } else if (msg.shardSeq() != last + 1) {
            gaps++;
            shardInSync.put(shard, false);
            books.forEach((k, b) -> {
                if (b.shardId() == shard) {
                    b.synced = false;
                }
            });
        }
        if (!wanted) {
            return Outcome.NOT_WANTED;
        }
        ClientBook b = books.get(msg.instrument());
        boolean fresh = b == null;
        if (fresh) {
            b = new ClientBook(msg.instrument(), shard, profile);
            books.put(msg.instrument(), b);
        }
        lastBook = b;
        if (snapshot) {
            boolean wasOut = !b.synced && b.version() > 0;
            b.apply(msg, true);
            b.synced = true;
            return wasOut ? Outcome.RESYNCED : Outcome.APPLIED;
        }
        if (fresh) {
            b.synced = Boolean.TRUE.equals(shardInSync.get(shard));
            if (b.synced || last == null) {
                // in sync: a new book. Or the very first message we ever see: keep it, partial
                b.apply(msg, false);
                return Outcome.APPLIED;
            }
        }
        if (!b.synced) {
            ignored++;
            return Outcome.IGNORED;
        }
        b.apply(msg, false);
        return Outcome.APPLIED;
    }

    /** Book touched by the last {@link #apply}. */
    ClientBook lastBook() {
        return lastBook;
    }

    /** Trade date roll: books of instruments no longer wanted go (yesterday's 1M date etc). */
    void retain(LongPredicate keep) {
        long[] keys = new long[books.size()];
        int n = books.keys(keys);
        for (int i = 0; i < n; i++) {
            if (!keep.test(keys[i])) {
                books.remove(keys[i]);
            }
        }
    }

    ClientBook book(long instrument) {
        return books.get(instrument);
    }

    void forEach(Consumer<ClientBook> c) {
        books.forEach((k, b) -> c.accept(b));
    }

    long gaps() {
        return gaps;
    }

    long ignored() {
        return ignored;
    }

    int size() {
        return books.size();
    }
}
