package com.turing.md.gateway;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Firmness;
import com.turing.md.common.EntryKind;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggBookUpdate;

/** Test books: EURUSD spot with LSEG (firm, sweepable) and a last look bank stream. */
final class Books {

    static final int LSEG = 1 << 16;
    static final int BANKA = (2 << 16) | 1;
    static final long EURUSD = InstrumentKey.spot(CcyPair.parse("EURUSD"), 20261204);
    static final byte FIRM = LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL);
    static final byte LL = LiquidityAttrs.of(LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, EntryKind.QUOTE);

    private Books() {
    }

    /**
     * bids 1.08495 (LSEG 1m + BankA 2m LL), 1.08490 (LSEG 3m)
     * asks 1.08500 (BankA 2m LL), 1.08505 (LSEG 5m)
     */
    static AggBook snapshot(long seq, long bidTopLseg) {
        AggBookSnapshot m = new AggBookSnapshot();
        m.reset();
        m.shardId(0).shardSeq(seq).instrument(EURUSD).tsAgg(1_000 + seq);
        m.bids().beginLevel(1_084_950, bidTopLseg + 2_000_000, bidTopLseg + 2_000_000, bidTopLseg, bidTopLseg);
        m.bids().addContribution(LSEG, bidTopLseg, bidTopLseg, FIRM, 1, 0);
        m.bids().addContribution(BANKA, 2_000_000, 2_000_000, LL, 1, 1);
        m.bids().beginLevel(1_084_900, 3_000_000, 3_000_000, 3_000_000, 3_000_000);
        m.bids().addContribution(LSEG, 3_000_000, 3_000_000, FIRM, 1, 0);
        m.asks().beginLevel(1_085_000, 2_000_000, 2_000_000, 0, 0);
        m.asks().addContribution(BANKA, 2_000_000, 2_000_000, LL, 1, 0);
        m.asks().beginLevel(1_085_050, 5_000_000, 5_000_000, 5_000_000, 5_000_000);
        m.asks().addContribution(LSEG, 5_000_000, 5_000_000, FIRM, 1, 0);
        return m;
    }

    /** Changes the 1.08490 bid to {@code qty} from LSEG. */
    static AggBook update(long seq, long qty) {
        AggBookUpdate m = new AggBookUpdate();
        m.reset();
        m.shardId(0).shardSeq(seq).instrument(EURUSD).tsAgg(1_000 + seq);
        m.bids().beginLevel(1_084_900, qty, qty, qty, qty);
        if (qty > 0) {
            m.bids().addContribution(LSEG, qty, qty, FIRM, 1, 0);
        }
        return m;
    }
}
