package com.turing.md.app;

import com.turing.md.common.InstrumentKey;
import com.turing.md.common.PriceScale;
import com.turing.md.common.Prices;
import com.turing.md.common.Quantities;
import com.turing.md.common.Side;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.transport.MdSubscription;
import com.turing.md.transport.MdTransport;
import com.turing.md.transport.StartPosition;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/** Text ladder of every book on a shard stream; the dev stack prints it with the stats. */
final class ConsoleLadder implements AutoCloseable {

    private static final int DEPTH = 5;

    private final AggBookMirror mirror = new AggBookMirror();
    private final MdSubscription sub;
    private final SourceRegistry sources;

    ConsoleLadder(MdTransport transport, String stream, SourceRegistry sources) {
        this.sources = sources;
        this.sub = transport.subscribe(stream, (m, p) -> {
            synchronized (mirror) {
                mirror.apply((AggBook) m);
            }
        }, StartPosition.atLatestSnapshot());
    }

    int doWork() {
        return sub.poll(256);
    }

    String render() {
        StringBuilder sb = new StringBuilder("\n");
        synchronized (mirror) {
            for (AggBookMirror.Book b : mirror.books()) {
                int scale = PriceScale.defaultFor(InstrumentKey.ccyPair(b.instrument()));
                sb.append(InstrumentKey.toString(b.instrument())).append(b.isSynced() ? "" : "  (syncing)").append('\n');
                List<AggBookMirror.Level> asks = new ArrayList<>(b.levels(Side.ASK));
                for (int i = Math.min(DEPTH, asks.size()) - 1; i >= 0; i--) {
                    line(sb, "        ", asks.get(i), scale);
                }
                Iterator<AggBookMirror.Level> bids = b.levels(Side.BID).iterator();
                for (int i = 0; i < DEPTH && bids.hasNext(); i++) {
                    line(sb, "  ", bids.next(), scale);
                }
            }
        }
        return sb.toString();
    }

    private void line(StringBuilder sb, String indent, AggBookMirror.Level l, int scale) {
        sb.append(indent);
        Prices.append(l.price(), scale, sb).append("  ").append(Quantities.toShortString(l.raw())).append("  [");
        for (int k = 0; k < l.contributions(); k++) {
            SourceInfo s = sources.get(l.sourceId(k));
            sb.append(k > 0 ? ", " : "").append(s == null ? "?" : s.name()).append(' ').append(Quantities.toShortString(l.qty(k)));
        }
        sb.append("]\n");
    }

    @Override
    public void close() {
        sub.close();
    }
}
