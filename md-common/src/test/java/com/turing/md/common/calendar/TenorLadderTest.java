package com.turing.md.common.calendar;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Dates;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenorLadderTest {

    private final ValueDateCalculator calc = new ValueDateCalculator(HolidayCalendars.bundled());
    private final int eurusd = CcyPair.parse("EURUSD");

    @Test
    void ordinaryWednesday() {
        // trade Wed 2 Dec 2026: ON Wed, TN Thu, spot Fri 4th, SN Mon 7th, 1W Fri 11th, 2W Fri 18th
        TenorLadder l = TenorLadder.resolve(eurusd, 20261202, TenorSet.parse("ON,TN,SN,1W,2W,1M"), calc);
        assertEquals(20261204, l.spotDate());
        assertEquals(20261202, l.valueDateOf(Tenor.ON));
        assertEquals(20261203, l.valueDateOf(Tenor.TN));
        assertEquals(20261207, l.valueDateOf(Tenor.SN));
        assertEquals(20261211, l.valueDateOf(Tenor.parse("1W")));
        assertEquals(20261218, l.valueDateOf(Tenor.parse("2W")));
        assertEquals(calc.valueDate(eurusd, 20261202, Tenor.parse("1M")), l.valueDateOf(Tenor.parse("1M")));
        List<String> labels = l.points().stream().map(TenorLadder.Point::label).toList();
        assertEquals(List.of("ON", "TN", "SP", "SN", "1W", "2W", "1M"), labels);
    }

    @Test
    void datesStrictlyIncreasing() {
        for (int trade = 20261201; trade < 20270301; trade = Dates.addDays(trade, 1)) {
            if (Dates.isWeekend(trade)) {
                continue;
            }
            TenorLadder l = TenorLadder.resolve(eurusd, trade, TenorSet.parse("ON,TN,SN,1W,2W,3W,1M,2M,3M,6M,9M,1Y,2Y"), calc);
            for (int i = 1; i < l.points().size(); i++) {
                assertTrue(l.points().get(i - 1).valueDate() < l.points().get(i).valueDate(), l.toString());
            }
        }
    }

    @Test
    void sameDateTenorsBecomeAliases() {
        TenorLadder l = TenorLadder.resolve(eurusd, 20261202, TenorSet.parse("SN,1D"), calc);
        TenorLadder.Point sn = l.points().get(1);
        assertEquals(Tenor.SN, sn.tenor());
        assertEquals(List.of(Tenor.parse("1D")), sn.aliases());
        assertEquals(sn.valueDate(), l.valueDateOf(Tenor.parse("1D")));
    }

    @Test
    void labelsAndBrokenDates() {
        TenorLadder l = TenorLadder.resolve(eurusd, 20261202, TenorSet.parse("1W"), calc);
        assertEquals("1W", l.labelOf(20261211));
        assertEquals("SP", l.labelOf(20261204));
        assertEquals("2026-12-15", l.labelOf(20261215));
        assertNull(l.tenorOf(20261215));
        assertEquals(Dates.NONE, l.valueDateOf(Tenor.parse("6M")));
        assertEquals(1, l.floorIndex(20261215));
        assertEquals(-1, l.floorIndex(20261201));
    }
}
