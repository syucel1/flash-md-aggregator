package com.turing.md.engine;

import com.turing.md.common.BookAction;
import com.turing.md.common.CcyPair;
import com.turing.md.common.EntryKind;
import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceInfo;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.SourceState;
import com.turing.md.schema.EventFlags;
import com.turing.md.schema.Header;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggBookUpdate;
import com.turing.md.schema.control.TradeDateRoll;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.Heartbeat;
import com.turing.md.schema.normalised.QuoteCancel;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.transport.StartPosition;
import com.turing.md.transport.inmem.InMemoryTransport;

import java.util.ArrayList;
import java.util.List;

/** Drives an EngineShard with hand-made normalised events and collects what it publishes. */
final class EngineFixture {

    static final String OUT = "md.aggregated.s1";
    static final int EURUSD = CcyPair.parse("EURUSD");
    static final long SPOT = InstrumentKey.spot(EURUSD, 20261204);
    static final int LSEG = SourceIds.venueOnly(1);
    static final int CBOE = SourceIds.venueOnly(2);
    static final byte SWEEP_FIRM = LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL);
    static final byte FA_LAST_LOOK = LiquidityAttrs.of(LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, EntryKind.QUOTE);
    static final long MS = 1_000_000L;

    final SourceRegistry sources;
    final InMemoryTransport transport = new InMemoryTransport();
    final EngineShard shard;
    long time = 1_796_216_000_000_000_000L;
    private long consumed;

    EngineFixture() {
        this(new EngineConfig(1).snapshotIntervalMillis(60_000));
    }

    EngineFixture(EngineConfig config) {
        this(config, new SourceRegistry()
                .add(new SourceInfo(LSEG, "LSEG", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 10, 2_000))
                .add(new SourceInfo(CBOE, "CBOEFX", 0, LiquidityType.SWEEPABLE, Firmness.FIRM, 5, 2_000)));
    }

    EngineFixture(EngineConfig config, SourceRegistry sources) {
        this.sources = sources;
        shard = new EngineShard(config, sources, transport.publisher(OUT), transport.snapshotIndex(OUT));
    }

    private void header(Header h, int source, long instrument, boolean last) {
        time += MS;
        h.venueId(SourceIds.venueId(source)).sourceId(source).instrument(instrument).tsRecv(time).tsNorm(time)
                .attrs(SWEEP_FIRM).flags(last ? EventFlags.LAST_IN_BATCH : 0);
    }

    void snapshot(int source, long instrument, long[][] bids, long[][] asks) {
        BookSnapshot s = new BookSnapshot();
        header(s.header(), source, instrument, true);
        for (long[] b : bids) {
            s.bids().addLevel(b[0], b[1]);
        }
        for (long[] a : asks) {
            s.asks().addLevel(a[0], a[1]);
        }
        shard.onMessage(s);
    }

    void delta(int source, long instrument, BookAction action, Side side, long px, long qty, boolean last) {
        BookDelta d = new BookDelta();
        header(d.header(), source, instrument, last);
        d.set(action, side, px, px, qty);
        shard.onMessage(d);
    }

    /** Full amount ladder; rungs are {size, price}. */
    void ladder(int source, long instrument, long quoteId, long expiryNs, long[][] bidRungs, long[][] askRungs) {
        QuoteLadder q = new QuoteLadder();
        header(q.header(), source, instrument, true);
        q.header().attrs(FA_LAST_LOOK);
        q.quoteId(quoteId).expiryNs(expiryNs);
        for (long[] r : bidRungs) {
            q.bids().add(r[0], r[1]);
        }
        for (long[] r : askRungs) {
            q.asks().add(r[0], r[1]);
        }
        shard.onMessage(q);
    }

    void cancel(int source, long instrument) {
        QuoteCancel c = new QuoteCancel();
        header(c.header(), source, instrument, true);
        c.reason(QuoteCancel.REASON_WITHDRAWN);
        shard.onMessage(c);
    }

    void status(int source, SourceState state) {
        SourceStatus s = new SourceStatus();
        header(s.header(), source, InstrumentKey.NONE, true);
        s.state(state).reason("test");
        shard.onMessage(s);
    }

    void roll(int previousTradeDate, int tradeDate) {
        time += MS;
        TradeDateRoll r = new TradeDateRoll();
        r.set(previousTradeDate, tradeDate, time);
        shard.onMessage(r);
    }

    void heartbeatAfter(long millis) {
        time += millis * MS;
        Heartbeat hb = new Heartbeat();
        hb.header().tsNorm(time).flags(EventFlags.LAST_IN_BATCH);
        shard.onMessage(hb);
    }

    /** Copies of everything published since the previous call. */
    List<AggBook> out() {
        List<AggBook> fresh = new ArrayList<>();
        transport.subscribe(OUT, (m, p) -> {
            AggBook copy = m instanceof AggBookSnapshot ? new AggBookSnapshot() : new AggBookUpdate();
            copy.copyFrom((AggBook) m);
            fresh.add(copy);
        }, StartPosition.at(consumed)).poll(Integer.MAX_VALUE);
        consumed += fresh.size();
        return fresh;
    }
}
