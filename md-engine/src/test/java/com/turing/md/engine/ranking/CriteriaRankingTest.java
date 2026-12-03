package com.turing.md.engine.ranking;

import com.turing.md.common.EntryKind;
import com.turing.md.common.Firmness;
import com.turing.md.common.LiquidityAttrs;
import com.turing.md.common.LiquidityType;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CriteriaRankingTest {

    private static final byte FIRM = LiquidityAttrs.of(LiquidityType.SWEEPABLE, Firmness.FIRM, EntryKind.LEVEL);
    private static final byte LL = LiquidityAttrs.of(LiquidityType.FULL_AMOUNT, Firmness.LAST_LOOK, EntryKind.QUOTE);

    @Test
    void defaultSpecBehavesExactlyLikeDefaultRanking() {
        RankingPolicy a = CriteriaRanking.parse("firm, priority, fresh, size");
        RankingPolicy b = new DefaultRanking();
        Random rnd = new Random(5);
        for (int i = 0; i < 100_000; i++) {
            int sa = rnd.nextInt(4);
            int sb = rnd.nextInt(4);
            byte aa = rnd.nextBoolean() ? FIRM : LL;
            byte ab = rnd.nextBoolean() ? FIRM : LL;
            int pa = rnd.nextInt(3);
            int pb = rnd.nextInt(3);
            long la = rnd.nextInt(3);
            long lb = rnd.nextInt(3);
            long qa = rnd.nextInt(3);
            long qb = rnd.nextInt(3);
            assertEquals(Integer.signum(b.compare(sa, aa, pa, la, qa, sb, ab, pb, lb, qb)),
                    Integer.signum(a.compare(sa, aa, pa, la, qa, sb, ab, pb, lb, qb)));
        }
    }

    @Test
    void lastLookCanBeADisplayFlagOnly() {
        RankingPolicy noPenalty = CriteriaRanking.parse("priority,fresh");
        // LL source with higher priority ranks first when firmness isn't a criterion
        assertTrue(noPenalty.compare(2, LL, 10, 0, 0, 1, FIRM, 5, 0, 0) < 0);
        assertTrue(new DefaultRanking().compare(2, LL, 10, 0, 0, 1, FIRM, 5, 0, 0) > 0);
    }

    @Test
    void alwaysEndsWithTheSourceIdTieBreak() {
        RankingPolicy r = CriteriaRanking.parse("size");
        assertTrue(r.compare(1, FIRM, 0, 0, 5, 2, FIRM, 0, 0, 5) < 0);
        assertTrue(r.compare(2, FIRM, 0, 0, 5, 1, FIRM, 0, 0, 5) > 0);
    }

    @Test
    void aliasesAndErrors() {
        assertEquals(4, CriteriaRanking.parse("firmness, age, qty, sweepable").criteria().length);
        assertThrows(IllegalArgumentException.class, () -> CriteriaRanking.parse("firm, cheapest"));
    }
}
