package com.turing.md.adapter.t360;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.raw.RawMdEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Which (symbol, LP) streams are currently live. When the session drops, every live stream is
 * withdrawn explicitly (QUOTE_CANCEL) instead of waiting for each ladder to expire: on a multi-bank
 * platform a dead session means every LP's prices are dead, right now.
 *
 * <p>Also answers "which LPs are streaming EURUSD", which ops ask more than anything else.
 *
 * <p>Not thread safe on its own; the adapter calls it from the FIX thread, or under its lock.
 */
public final class LpStreams {

    /** One live stream. */
    public record Stream(String symbol, String lp, long firstNanos, long lastNanos, long ladders) {
    }

    private static final class State {
        final long first;
        long last;
        long count;

        State(long first) {
            this.first = first;
            this.last = first;
        }
    }

    private final Map<String, Map<String, State>> bySymbol = new HashMap<>();
    private long withdrawnOnDisconnect;

    public void onLadder(String symbol, String lp, boolean live, long now) {
        if (live) {
            State s = bySymbol.computeIfAbsent(symbol, k -> new HashMap<>()).computeIfAbsent(lp, k -> new State(now));
            s.last = now;
            s.count++;
        } else {
            Map<String, State> lps = bySymbol.get(symbol);
            if (lps != null) {
                lps.remove(lp);
                if (lps.isEmpty()) {
                    bySymbol.remove(symbol);
                }
            }
        }
    }

    /** Writes a QUOTE_CANCEL for every live stream and forgets them all. Returns how many. */
    public int withdrawAll(RawEventWriter writer, long tsRecv, String why) {
        int n = 0;
        for (Map.Entry<String, Map<String, State>> e : bySymbol.entrySet()) {
            for (String lp : e.getValue().keySet()) {
                writer.begin(tsRecv).kind(RawMdEvent.Kind.QUOTE_CANCEL).symbol(e.getKey()).lpName(lp).quoteRef(why)
                        .flags(EventFlags.LAST_IN_BATCH);
                writer.publish();
                n++;
            }
        }
        bySymbol.clear();
        withdrawnOnDisconnect += n;
        return n;
    }

    /** Streams silent for longer than {@code maxQuietNanos}: an LP that stopped without a withdrawal. */
    public List<Stream> quietFor(long now, long maxQuietNanos) {
        List<Stream> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, State>> e : bySymbol.entrySet()) {
            for (Map.Entry<String, State> l : e.getValue().entrySet()) {
                State s = l.getValue();
                if (now - s.last > maxQuietNanos) {
                    out.add(new Stream(e.getKey(), l.getKey(), s.first, s.last, s.count));
                }
            }
        }
        out.sort((a, b) -> a.symbol().equals(b.symbol()) ? a.lp().compareTo(b.lp()) : a.symbol().compareTo(b.symbol()));
        return out;
    }

    public List<String> lpsFor(String symbol) {
        Map<String, State> lps = bySymbol.get(symbol);
        if (lps == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>(lps.keySet());
        out.sort(null);
        return out;
    }

    public int liveCount() {
        int n = 0;
        for (Map<String, State> m : bySymbol.values()) {
            n += m.size();
        }
        return n;
    }

    public long withdrawnOnDisconnect() {
        return withdrawnOnDisconnect;
    }
}
