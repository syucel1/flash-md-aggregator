package com.turing.md.schema;

import com.turing.md.common.BookAction;
import com.turing.md.common.CcyPair;
import com.turing.md.common.EntryKind;
import com.turing.md.common.Firmness;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.InstrumentState;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.common.SourceIds;
import com.turing.md.common.SourceState;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggViews;
import com.turing.md.schema.control.TradeDateRoll;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.InstrumentStatus;
import com.turing.md.schema.normalised.NormalisedEvent;
import com.turing.md.schema.normalised.QuoteCancel;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.schema.normalised.TradePrint;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;

/** Fills every message type with non-default values so round trips actually prove something. */
final class Fixtures {

    static final long EURUSD_SPOT = InstrumentKey.spot(CcyPair.parse("EURUSD"), 20261204);

    private Fixtures() {
    }

    static void fill(MdMessage m) {
        if (m instanceof NormalisedEvent e) {
            e.header().venueId(3).sourceId(SourceIds.of(3, 2)).instrument(EURUSD_SPOT).venueSeq(1001).adapterSeq(77)
                    .tsVenue(1_796_216_000_000_000_000L).tsRecv(1_796_216_000_000_010_000L).tsNorm(1_796_216_000_000_015_000L)
                    .flags(EventFlags.LAST_IN_BATCH).attrs(LiquidityAttrs.of(LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, EntryKind.QUOTE));
        }
        if (m instanceof BookSnapshot s) {
            s.bids().addLevel(1_053_120, 2_000_000).addLevel(1_053_110, 5_000_000);
            s.asks().add(1_053_130, 1_000_000, 991).add(1_053_140, 3_000_000, 992).add(1_053_150, 10_000_000, 993);
        } else if (m instanceof BookDelta d) {
            d.set(BookAction.CHANGE, Side.ASK, 42, 1_053_130, 4_000_000);
        } else if (m instanceof QuoteLadder q) {
            q.quoteId(123456789L).expiryNs(1_796_216_001_000_000_000L);
            q.bids().add(1_000_000, 1_053_110).add(5_000_000, 1_053_100);
            q.asks().add(1_000_000, 1_053_150).add(5_000_000, 1_053_160).add(10_000_000, 1_053_180);
            q.tenorCode("1M").spotRef(1_051_900).points(1_210, 1_250);
        } else if (m instanceof QuoteCancel c) {
            c.quoteId(55).reason(QuoteCancel.REASON_EXPIRED);
        } else if (m instanceof SourceStatus s) {
            s.state(SourceState.RECOVERING).reason("gap 105 after 103");
        } else if (m instanceof InstrumentStatus s) {
            s.state(InstrumentState.HALTED);
        } else if (m instanceof TradePrint t) {
            t.set(1_053_125, 2_000_000, Side.ASK.code());
        } else if (m instanceof RawMdEvent r) {
            r.venueId(3).adapterSeq(9).venueSeq(140).tsVenue(1).tsRecv(2).flags(1).kind(RawMdEvent.Kind.INCREMENTAL)
                    .symbol("EUR/USD").tenor("SP").lpName("BankA").quoteRef("Q-1-abc").settlDate(20261204).statusCode(0)
                    .expiryNs(1_796_216_001_000_000_000L).priceKind(RawMdEvent.PRICE_POINTS).spotRef(105190, -5);
            r.addEntry(0, 0, 1_05312, 105312, -5, 2, 6, 0).addEntry(2, 1, 7_001, 105313, -5, 15, 5, 1);
        } else if (m instanceof RawSessionEvent r) {
            r.venueId(3).adapterSeq(10).tsRecv(5).type(RawSessionEvent.Type.GAP_DETECTED).lpName("").text("expected 104 got 105");
        } else if (m instanceof AggViews v) {
            v.header(1, 77, 5000, EURUSD_SPOT, 88, AggViews.FLAG_SNAPSHOT);
            int b = v.addBand(1_000_000);
            v.sweep(b, 0, 1_053_120, 1_053_120, 1_000_000).sweep(b, 1, 1_053_131, 1_053_140, 1_000_000);
            v.fa(b, 1, 1_053_150, SourceIds.of(2, 7), 1_053_160, SourceIds.of(3, 1));
            v.combined(b, 1, 1_053_130, 1_053_130, 1_000_000);
            int b2 = v.addBand(50_000_000);
            v.sweep(b2, 1, Prices.NULL, 1_053_190, 21_000_000);
            v.addAllocation(b, 1, SourceIds.of(1, 0), 1_000_000, 1_053_130);
            v.addAllocation(b2, 1, SourceIds.of(2, 7), 10_000_000, 1_053_180);
        } else if (m instanceof AggBook a) {
            a.shardId(1).shardSeq(5000).instrument(EURUSD_SPOT).tsAgg(77).trigger(SourceIds.of(1, 0), 10, 20)
                    .bestPrices(1_053_120, 1_053_130).flags(AggBook.FLAG_STATE_CHANGE);
            byte sweep = LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL);
            byte fa = LiquidityAttrs.of(LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, EntryKind.QUOTE);
            a.bids().beginLevel(1_053_120, 3_000_000, 3_000_000, 2_000_000, 2_000_000);
            a.bids().addContribution(SourceIds.of(1, 0), 2_000_000, 2_000_000, sweep, 100, 0);
            a.bids().addContribution(SourceIds.of(2, 7), 1_000_000, 1_000_000, fa, 90, 1);
            a.asks().beginLevel(1_053_130, 1_000_000, 1_000_000, 1_000_000, 1_000_000);
            a.asks().addContribution(SourceIds.of(1, 0), 1_000_000, 1_000_000, sweep, 101, 0);
            a.asks().beginLevel(1_053_140, 0, 0, 0, 0); // removed level in an update
        } else if (m instanceof TradeDateRoll r) {
            r.set(20261203, 20261204, 99);
        }
    }
}
