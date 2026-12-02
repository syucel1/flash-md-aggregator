package com.turing.md.engine.view;

import com.turing.md.common.Prices;
import com.turing.md.common.Side;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Design doc 03 §9 worked example (EUR/USD offers), scale 6. */
class ViewMathTest {

    private static final int LSEG = 1 << 16;
    private static final int CBOE = 2 << 16;
    private static final int T360_BANKA = (3 << 16) | 7;
    private static final int BANKA_DIRECT = 4 << 16;
    private static final long LP7 = (1L << 40) | 7;
    private static final long M = 1_000_000;

    /** Offers of the worked example; BankA on two venues shares one ticket (duplicate policy MAX). */
    private static SideLiquidity offers() {
        SideLiquidity l = new SideLiquidity();
        l.clear(Side.ASK);
        l.addSweep(LSEG, 1_053_150, 2 * M, -10);
        l.addSweep(LSEG, 1_053_160, 3 * M, -10);
        l.addSweep(CBOE, 1_053_150, M, -5);
        l.addRung(LP7, T360_BANKA, M, 1_053_150);
        l.addRung(LP7, T360_BANKA, 5 * M, 1_053_170);
        l.addRung(LP7, BANKA_DIRECT, M, 1_053_150);
        l.addRung(LP7, BANKA_DIRECT, 5 * M, 1_053_160);
        l.addRung(LP7, BANKA_DIRECT, 10 * M, 1_053_180);
        l.finish();
        return l;
    }

    @Test
    void sweepVwapRoundsAgainstTheBuyer() {
        ViewMath.Fill f = new ViewMath.Fill();
        ViewMath.sweep(offers(), 5 * M, f);
        // 2m LSEG + 1m Cboe at .05315, 2m LSEG at .05316
        assertEquals(1_053_154, f.vwap);
        assertEquals(1_053_160, f.worst);
        assertEquals(5 * M, f.filled);

        ViewMath.sweep(offers(), 4 * M, f);
        // (3 x 1053150 + 1 x 1053160) / 4 = 1053152.5 -> buyer pays 1053153
        assertEquals(1_053_153, f.vwap);
    }

    @Test
    void sweepThatCannotFillReportsWhatItCould() {
        ViewMath.Fill f = new ViewMath.Fill();
        ViewMath.sweep(offers(), 10 * M, f);
        assertEquals(Prices.NULL, f.vwap);
        assertEquals(6 * M, f.filled);
        assertEquals(1_053_160, f.worst);
    }

    @Test
    void sweepTieBreakIsPriorityThenSource() {
        SideLiquidity l = offers();
        assertEquals(LSEG, l.sweepSource[0], "LSEG priority 10 before Cboe 5 at the same price");
        assertEquals(CBOE, l.sweepSource[1]);
    }

    @Test
    void fullAmountUsesTheBestMemberOfTheLpGroupAsOneCandidate() {
        ViewMath.FaBest fa = new ViewMath.FaBest();
        ViewMath.fullAmount(offers(), 5 * M, fa);
        assertEquals(1_053_160, fa.price, "BankA direct beats BankA via 360T at 5m");
        assertEquals(BANKA_DIRECT, fa.source);
        assertEquals(Prices.NULL, fa.price2, "same LP: not a second candidate");
        ViewMath.fullAmount(offers(), 3 * M, fa);
        assertEquals(1_053_160, fa.price, "3m is dealt on the smallest rung that can take it: 5m");
        ViewMath.fullAmount(offers(), 20 * M, fa);
        assertEquals(Prices.NULL, fa.price);
    }

    @Test
    void secondBestFromAnotherLp() {
        SideLiquidity l = offers();
        l.addRung(99, 99, 5 * M, 1_053_165);
        l.finish();
        ViewMath.FaBest fa = new ViewMath.FaBest();
        ViewMath.fullAmount(l, 5 * M, fa);
        assertEquals(1_053_160, fa.price);
        assertEquals(1_053_165, fa.price2);
        assertEquals(99, fa.source2);
    }

    @Test
    void combinedGreedyWorkedExample() {
        ViewMath.Combined c = new ViewMath.Combined();
        ViewMath.combined(offers(), 10 * M, c);
        // sweep 2m LSEG + 1m Cboe @ .05315, BankA 1m @ .05315 -> upgraded later,
        // sweep 3m LSEG @ .05316, BankA ticket grows to 4m on its 5m rung @ .05316
        assertEquals(10 * M, c.fill.filled);
        assertEquals((3 * 1_053_150 + 7 * 1_053_160) / 10, c.fill.vwap);
        assertEquals(1_053_160, c.fill.worst);
        assertEquals(4, c.allocCount);
        long bankA = 0;
        for (int i = 0; i < c.allocCount; i++) {
            if (c.allocSource[i] == BANKA_DIRECT) {
                bankA = c.allocQty[i];
                assertEquals(1_053_160, c.allocPx[i]);
            }
        }
        assertEquals(4 * M, bankA, "one ticket per LP, at the rung price that covers it");
    }

    @Test
    void combinedBeatsOrMatchesSweepAlone() {
        ViewMath.Combined c = new ViewMath.Combined();
        ViewMath.Fill f = new ViewMath.Fill();
        for (long q = M; q <= 6 * M; q += M) {
            ViewMath.combined(offers(), q, c);
            ViewMath.sweep(offers(), q, f);
            assertTrue(c.fill.vwap <= f.vwap, "at " + q);
        }
        ViewMath.combined(offers(), 30 * M, c);
        assertEquals(Prices.NULL, c.fill.vwap);
        assertEquals(16 * M, c.fill.filled, "6m sweepable + 10m (largest BankA rung)");
    }

    @Test
    void bidSideRoundsDownForTheSeller() {
        SideLiquidity l = new SideLiquidity();
        l.clear(Side.BID);
        l.addSweep(LSEG, 1_053_140, M, 0);
        l.addSweep(CBOE, 1_053_130, M, 0);
        l.addSweep(LSEG, 1_053_110, M, 0);
        l.finish();
        assertEquals(1_053_140, l.sweepPx[0], "bids best (highest) first");
        ViewMath.Fill f = new ViewMath.Fill();
        ViewMath.sweep(l, 2 * M, f);
        assertEquals(1_053_135, f.vwap);
        ViewMath.sweep(l, 3 * M, f);
        // (140 + 130 + 110) / 3 = 126.67 -> seller gets 126
        assertEquals(1_053_126, f.vwap);
        assertEquals(1_053_110, f.worst);
    }

    @Test
    void emptySideAndReuse() {
        SideLiquidity l = new SideLiquidity();
        l.clear(Side.ASK);
        l.finish();
        assertTrue(l.isEmpty());
        ViewMath.Combined c = new ViewMath.Combined();
        ViewMath.combined(l, M, c);
        assertEquals(0, c.fill.filled);
        assertEquals(Prices.NULL, c.fill.worst);
        // reuse after a big one
        ViewMath.combined(offers(), 10 * M, c);
        ViewMath.combined(l, M, c);
        assertEquals(0, c.allocCount);
    }
}
