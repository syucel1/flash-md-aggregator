package com.turing.md.engine;

import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import com.turing.md.engine.book.BookView;
import com.turing.md.engine.book.LadderBook;
import com.turing.md.engine.view.SideLiquidity;
import com.turing.md.engine.view.SizeBands;
import com.turing.md.engine.view.ViewMath;
import com.turing.md.schema.aggregated.AggViews;

/**
 * Computes an instrument's {@link AggViews} from its source books (design doc 03 §4), under the
 * EFFECTIVE profile: only UP, not halted, not indicative, not off-market sources count.
 *
 * <p>Sweepable sources contribute their price levels; ladder sources their rungs. Sources of the
 * same LP (lpId) under a non-SUM duplicate policy share one ticket - the bank won't fill us twice
 * because we asked on two venues.
 *
 * <p>All scratch is held here and reused: no allocation per call once warmed up.
 */
final class ViewBuilder {

    private static final int[] SIDES = {0, 1};

    private final EngineConfig config;
    private final SideLiquidity liq = new SideLiquidity();
    private final ViewMath.Fill fill = new ViewMath.Fill();
    private final ViewMath.FaBest fa = new ViewMath.FaBest();
    private final ViewMath.Combined combined = new ViewMath.Combined();

    ViewBuilder(EngineConfig config) {
        this.config = config;
    }

    /**
     * Fills {@code out} (already reset, header set by the caller) with every band for both sides.
     * Returns false when the instrument has no bands.
     */
    boolean compute(AggregatedBook ab, long[] bands, AggViews out) {
        if (bands.length == 0) {
            return false;
        }
        for (long b : bands) {
            out.addBand(b);
        }
        SizeBands sb = config.sizeBands();
        for (int s : SIDES) {
            Side side = s == 0 ? Side.BID : Side.ASK;
            load(ab, side);
            for (int b = 0; b < bands.length; b++) {
                long q = bands[b];
                ViewMath.sweep(liq, q, fill);
                out.sweep(b, s, fill.vwap, fill.worst, fill.filled);
                ViewMath.fullAmount(liq, q, fa);
                out.fa(b, s, fa.price, fa.source, fa.price2, fa.source2);
                ViewMath.combined(liq, q, combined);
                out.combined(b, s, combined.fill.vwap, combined.fill.worst, combined.fill.filled);
                if (sb.allocations()) {
                    for (int i = 0; i < combined.allocCount; i++) {
                        out.addAllocation(b, s, combined.allocSource[i], combined.allocQty[i], combined.allocPx[i]);
                    }
                }
            }
        }
        return true;
    }

    private void load(AggregatedBook ab, Side side) {
        liq.clear(side);
        for (int i = 0; i < ab.sourceCount(); i++) {
            SourceBook sb = ab.source(i);
            byte attrs = sb.attrs();
            if (!sb.isEffective() || LiquidityAttrs.isIndicative(attrs) || LiquidityAttrs.isOffMarket(attrs)) {
                continue;
            }
            if (sb.isLadder()) {
                LadderBook l = sb.ladder();
                long ticket = ticketKey(sb);
                for (int r = 0; r < l.rungCount(side); r++) {
                    liq.addRung(ticket, sb.sourceId(), l.rungSize(side, r), l.rungPrice(side, r));
                }
            } else {
                BookView v = sb.view();
                int rank = -sb.source().priority(); // higher priority first on equal prices
                for (int lvl = 0; lvl < v.levelCount(side); lvl++) {
                    long px = v.price(side, lvl);
                    if (!Prices.isNull(px)) {
                        liq.addSweep(sb.sourceId(), px, v.rawQty(side, lvl), rank);
                    }
                }
            }
        }
        liq.finish();
    }

    private long ticketKey(SourceBook sb) {
        int lp = sb.source().lpId();
        if (lp != 0 && config.duplicatePolicy(lp) != DuplicatePolicy.SUM) {
            return (1L << 40) | lp;
        }
        return sb.sourceId() & 0xFFFF_FFFFL;
    }
}
