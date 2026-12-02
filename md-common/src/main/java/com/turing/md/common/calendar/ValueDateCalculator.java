package com.turing.md.common.calendar;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Currencies;
import com.turing.md.common.Dates;

/**
 * Spot and tenor value dates for FX (design doc 02 §5.1).
 *
 * <p>Conventions implemented:
 * <ul>
 *   <li><b>Spot lag</b>: T+2, or T+1 for USD/CAD, USD/TRY, USD/RUB, USD/PHP.</li>
 *   <li><b>Intermediate days</b> (T+1 of a T+2 pair) must be business days of both currencies,
 *       except that a USD holiday does not count for a pair that has a USD leg.</li>
 *   <li><b>The spot date</b> must be a business day of both currencies <i>and</i> of USD, also for
 *       crosses (EUR/GBP does not settle on a USD holiday).</li>
 *   <li><b>ON / TN</b>: trade date / T+1, rolled forward to a day good for both currencies.</li>
 *   <li><b>SN, nD, nW</b>: from spot, calendar days, rolled Following.</li>
 *   <li><b>nM, nY</b>: from spot, Modified Following, with the end-end rule: if spot is the last
 *       good day of its month, the value date is the last good day of the target month.</li>
 * </ul>
 * "Good day" for forward value dates = business day in both currencies and USD.
 *
 * <p>Not on the hot path: the normaliser resolves dates per (pair, tenor) once per trade date and
 * caches them. Still allocation free, because why not.
 */
public final class ValueDateCalculator {

    /** Safety net: no real calendar has 30 consecutive non-business days. */
    private static final int MAX_ROLL_DAYS = 30;

    private final HolidayCalendars calendars;
    private final HolidayCalendar usd;

    public ValueDateCalculator(HolidayCalendars calendars) {
        this.calendars = calendars;
        this.usd = calendars.get(Currencies.USD);
    }

    public int spotDate(int ccyPair, int tradeDate) {
        HolidayCalendar base = calendars.get(CcyPair.base(ccyPair));
        HolidayCalendar quote = calendars.get(CcyPair.quote(ccyPair));
        boolean usdLeg = CcyPair.hasUsdLeg(ccyPair);
        int lag = CcyPair.spotLag(ccyPair);

        int d = tradeDate;
        for (int i = 1; i < lag; i++) {
            d = nextIntermediateDay(d, base, quote, usdLeg);
        }
        // last step: must be good for both ccys AND usd
        d = Dates.addDays(d, 1);
        return rollFollowing(d, base, quote, usd);
    }

    /** Value date for a tenor. {@link Tenor#BROKEN} is rejected: broken dates come from the venue. */
    public int valueDate(int ccyPair, int tradeDate, Tenor tenor) {
        HolidayCalendar base = calendars.get(CcyPair.base(ccyPair));
        HolidayCalendar quote = calendars.get(CcyPair.quote(ccyPair));
        switch (tenor.unit()) {
            case ON:
                return rollFollowing(tradeDate, base, quote, null);
            case TN:
                return rollFollowing(Dates.addDays(rollFollowing(tradeDate, base, quote, null), 1), base, quote, null);
            case SPOT:
                return spotDate(ccyPair, tradeDate);
            case SN:
                return rollFollowing(Dates.addDays(spotDate(ccyPair, tradeDate), 1), base, quote, usd);
            case DAY:
                return rollFollowing(Dates.addDays(spotDate(ccyPair, tradeDate), tenor.amount()), base, quote, usd);
            case WEEK:
                return rollFollowing(Dates.addDays(spotDate(ccyPair, tradeDate), 7 * tenor.amount()), base, quote, usd);
            case MONTH:
                return monthsFromSpot(ccyPair, tradeDate, tenor.amount(), base, quote);
            case YEAR:
                return monthsFromSpot(ccyPair, tradeDate, 12 * tenor.amount(), base, quote);
            case BROKEN:
                throw new IllegalArgumentException("broken date tenor has no computed value date");
            default:
                throw new IllegalArgumentException("unsupported tenor " + tenor);
        }
    }

    private int monthsFromSpot(int ccyPair, int tradeDate, int months, HolidayCalendar base, HolidayCalendar quote) {
        int spot = spotDate(ccyPair, tradeDate);
        if (isLastGoodDayOfMonth(spot, base, quote, usd)) {
            int target = Dates.lastDayOfMonth(Dates.addMonths(spot, months));
            return rollPreceding(target, base, quote, usd);
        }
        int target = Dates.addMonths(spot, months);
        int rolled = rollFollowing(target, base, quote, usd);
        if (Dates.month(rolled) != Dates.month(target)) {
            // modified following: don't roll into the next month
            rolled = rollPreceding(target, base, quote, usd);
        }
        return rolled;
    }

    private boolean isLastGoodDayOfMonth(int d, HolidayCalendar a, HolidayCalendar b, HolidayCalendar c) {
        int next = rollFollowing(Dates.addDays(d, 1), a, b, c);
        return Dates.month(next) != Dates.month(d);
    }

    private int nextIntermediateDay(int d, HolidayCalendar base, HolidayCalendar quote, boolean usdLeg) {
        for (int i = 0; i < MAX_ROLL_DAYS; i++) {
            d = Dates.addDays(d, 1);
            boolean ok;
            if (usdLeg) {
                // only the non-USD leg's holidays count on T+1; weekends always count
                HolidayCalendar other = base.currency() == Currencies.USD ? quote : base;
                ok = other.isBusinessDay(d) && !usd.isWeekend(d);
            } else {
                ok = base.isBusinessDay(d) && quote.isBusinessDay(d);
            }
            if (ok) {
                return d;
            }
        }
        throw new IllegalStateException("no business day within " + MAX_ROLL_DAYS + " days of " + d);
    }

    private static boolean isGood(int d, HolidayCalendar a, HolidayCalendar b, HolidayCalendar c) {
        return a.isBusinessDay(d) && b.isBusinessDay(d) && (c == null || c.isBusinessDay(d));
    }

    static int rollFollowing(int d, HolidayCalendar a, HolidayCalendar b, HolidayCalendar c) {
        for (int i = 0; i < MAX_ROLL_DAYS; i++) {
            if (isGood(d, a, b, c)) {
                return d;
            }
            d = Dates.addDays(d, 1);
        }
        throw new IllegalStateException("no good day within " + MAX_ROLL_DAYS + " days");
    }

    static int rollPreceding(int d, HolidayCalendar a, HolidayCalendar b, HolidayCalendar c) {
        for (int i = 0; i < MAX_ROLL_DAYS; i++) {
            if (isGood(d, a, b, c)) {
                return d;
            }
            d = Dates.addDays(d, -1);
        }
        throw new IllegalStateException("no good day within " + MAX_ROLL_DAYS + " days");
    }
}
