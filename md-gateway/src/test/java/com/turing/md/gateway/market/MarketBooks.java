package com.turing.md.gateway.market;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Firmness;
import com.turing.md.common.EntryKind;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggViews;

import java.time.Instant;

/** One level a side books, for spot and outrights, at a fixed morning in December. */
final class MarketBooks {

    static final int EURUSD = CcyPair.parse("EURUSD");
    static final int LSEG = 1 << 16;
    static final int BANKA = (2 << 16) | 1;
    /** Wed 2 Dec 2026, 10:00 UTC: trade date 2026-12-02, spot 2026-12-04. */
    static final long TS = Instant.parse("2026-12-02T10:00:00Z").toEpochMilli() * 1_000_000L;
    static final byte FIRM = LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL);

    private static long seq;

    private MarketBooks() {
    }

    static AggBook book(long instrument, long bid, long ask, long ts) {
        AggBookSnapshot m = new AggBookSnapshot();
        m.reset();
        m.shardId(0).shardSeq(++seq).instrument(instrument).tsAgg(ts);
        if (bid != 0) {
            m.bids().beginLevel(bid, 1_000_000, 1_000_000, 1_000_000, 1_000_000);
            m.bids().addContribution(LSEG, 1_000_000, 1_000_000, FIRM, 1, 0);
        }
        if (ask != 0) {
            m.asks().beginLevel(ask, 2_000_000, 2_000_000, 2_000_000, 2_000_000);
            m.asks().addContribution(LSEG, 1_000_000, 1_000_000, FIRM, 1, 0);
            m.asks().addContribution(BANKA, 1_000_000, 1_000_000, FIRM, 1, 1);
        }
        return m;
    }

    static AggBook book(long instrument, long bid, long ask) {
        return book(instrument, bid, ask, TS);
    }

    /** One 1m band and one 5m band, the second only half filled on the ask. */
    static AggViews views(long instrument, long viewSeq) {
        AggViews v = new AggViews();
        v.reset();
        v.header(0, viewSeq, 7, instrument, TS, 0);
        int b = v.addBand(1_000_000);
        v.sweep(b, 0, 1_084_950, 1_084_950, 1_000_000).sweep(b, 1, 1_085_000, 1_085_000, 1_000_000);
        v.fa(b, 0, 1_084_950, LSEG, com.turing.md.common.Prices.NULL, 0).fa(b, 1, 1_085_000, BANKA, 1_085_010, LSEG);
        v.combined(b, 0, 1_084_950, 1_084_950, 1_000_000).combined(b, 1, 1_085_000, 1_085_000, 1_000_000);
        b = v.addBand(5_000_000);
        v.sweep(b, 0, 1_084_930, 1_084_900, 5_000_000).sweep(b, 1, 1_085_010, 1_085_050, 2_500_000);
        v.fa(b, 0, com.turing.md.common.Prices.NULL, 0, com.turing.md.common.Prices.NULL, 0)
                .fa(b, 1, com.turing.md.common.Prices.NULL, 0, com.turing.md.common.Prices.NULL, 0);
        v.combined(b, 0, 1_084_935, 1_084_900, 5_000_000).combined(b, 1, 1_085_012, 1_085_050, 2_500_000);
        return v;
    }
}
