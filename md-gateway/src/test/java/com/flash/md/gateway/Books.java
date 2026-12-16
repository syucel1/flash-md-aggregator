package com.flash.md.gateway;

import com.flash.md.common.CcyPair;
import com.flash.md.common.Firmness;
import com.flash.md.common.EntryKind;
import com.flash.md.common.InstrumentKey;
import com.flash.md.common.LiquidityAttrs;
import com.flash.md.common.LiquidityType;
import com.flash.md.schema.aggregated.AggBook;
import com.flash.md.schema.aggregated.AggBookSnapshot;
import com.flash.md.schema.aggregated.AggBookUpdate;

/** Test books: EURUSD spot with CLOB (firm, sweepable) and a last look bank stream. */
final class Books {

    static final int CLOB = 1 << 16;
    static final int BANKA = (2 << 16) | 1;
    static final long EURUSD = InstrumentKey.spot(CcyPair.parse("EURUSD"), 20261204);
    static final byte FIRM = LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL);
    static final byte LL = LiquidityAttrs.of(LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, EntryKind.QUOTE);

    private Books() {
    }

    /**
     * bids 1.08495 (CLOB 1m + BankA 2m LL), 1.08490 (CLOB 3m)
     * asks 1.08500 (BankA 2m LL), 1.08505 (CLOB 5m)
     */
    static AggBook snapshot(long seq, long bidTopClob) {
        AggBookSnapshot m = new AggBookSnapshot();
        m.reset();
        m.shardId(0).shardSeq(seq).instrument(EURUSD).tsAgg(1_000 + seq);
        m.bids().beginLevel(1_084_950, bidTopClob + 2_000_000, bidTopClob + 2_000_000, bidTopClob, bidTopClob);
        m.bids().addContribution(CLOB, bidTopClob, bidTopClob, FIRM, 1, 0);
        m.bids().addContribution(BANKA, 2_000_000, 2_000_000, LL, 1, 1);
        m.bids().beginLevel(1_084_900, 3_000_000, 3_000_000, 3_000_000, 3_000_000);
        m.bids().addContribution(CLOB, 3_000_000, 3_000_000, FIRM, 1, 0);
        m.asks().beginLevel(1_085_000, 2_000_000, 2_000_000, 0, 0);
        m.asks().addContribution(BANKA, 2_000_000, 2_000_000, LL, 1, 0);
        m.asks().beginLevel(1_085_050, 5_000_000, 5_000_000, 5_000_000, 5_000_000);
        m.asks().addContribution(CLOB, 5_000_000, 5_000_000, FIRM, 1, 0);
        return m;
    }

    /** Changes the 1.08490 bid to {@code qty} from CLOB. */
    static AggBook update(long seq, long qty) {
        AggBookUpdate m = new AggBookUpdate();
        m.reset();
        m.shardId(0).shardSeq(seq).instrument(EURUSD).tsAgg(1_000 + seq);
        m.bids().beginLevel(1_084_900, qty, qty, qty, qty);
        if (qty > 0) {
            m.bids().addContribution(CLOB, qty, qty, FIRM, 1, 0);
        }
        return m;
    }
}
