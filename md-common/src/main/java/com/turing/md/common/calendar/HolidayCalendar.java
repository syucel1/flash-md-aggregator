package com.turing.md.common.calendar;

import com.turing.md.common.Currencies;
import com.turing.md.common.Dates;

import java.util.Arrays;

/**
 * Non-business days of one currency: weekends plus a sorted array of holidays (yyyymmdd).
 * Immutable; lookups are a binary search, no allocation.
 */
public final class HolidayCalendar {

    /** ISO day-of-week bit mask; Saturday + Sunday by default. */
    public static final int SAT_SUN = (1 << 6) | (1 << 7);

    private final int currency;
    private final int[] holidays;
    private final int weekendMask;
    private final int firstYear;
    private final int lastYear;
    private final boolean complete;

    private HolidayCalendar(int currency, int[] holidays, int weekendMask, boolean complete) {
        this.currency = currency;
        this.holidays = holidays;
        this.weekendMask = weekendMask;
        this.complete = complete;
        this.firstYear = holidays.length == 0 ? 0 : Dates.year(holidays[0]);
        this.lastYear = holidays.length == 0 ? 0 : Dates.year(holidays[holidays.length - 1]);
    }

    public static HolidayCalendar of(int currency, int[] holidays) {
        return of(currency, holidays, SAT_SUN);
    }

    public static HolidayCalendar of(int currency, int[] holidays, int weekendMask) {
        int[] sorted = Arrays.stream(holidays).distinct().sorted().toArray();
        for (int d : sorted) {
            if (!Dates.isValid(d)) {
                throw new IllegalArgumentException(Currencies.toAlpha(currency) + ": invalid holiday " + d);
            }
        }
        return new HolidayCalendar(currency, sorted, weekendMask, true);
    }

    /** Weekends only. Used when no calendar is configured; {@link #isComplete()} returns false so it can be alerted on. */
    public static HolidayCalendar weekendsOnly(int currency) {
        return new HolidayCalendar(currency, new int[0], SAT_SUN, false);
    }

    public int currency() {
        return currency;
    }

    public boolean isWeekend(int yyyymmdd) {
        return (weekendMask & (1 << Dates.dayOfWeek(yyyymmdd))) != 0;
    }

    public boolean isHoliday(int yyyymmdd) {
        return Arrays.binarySearch(holidays, yyyymmdd) >= 0;
    }

    public boolean isBusinessDay(int yyyymmdd) {
        return !isWeekend(yyyymmdd) && !isHoliday(yyyymmdd);
    }

    /** False for the weekends-only fallback. */
    public boolean isComplete() {
        return complete;
    }

    /** True if the holiday list covers {@code year}. Dates beyond the data are almost certainly wrong. */
    public boolean covers(int year) {
        return complete && year >= firstYear && year <= lastYear;
    }

    public int holidayCount() {
        return holidays.length;
    }

    @Override
    public String toString() {
        return "HolidayCalendar[" + Currencies.toAlpha(currency) + ", " + holidays.length + " holidays"
                + (complete ? ", " + firstYear + "-" + lastYear : ", WEEKENDS ONLY") + "]";
    }
}
