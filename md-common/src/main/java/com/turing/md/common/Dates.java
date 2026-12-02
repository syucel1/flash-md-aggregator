package com.turing.md.common;

import java.time.DayOfWeek;
import java.time.LocalDate;

/**
 * Dates as {@code int yyyymmdd}, with allocation-free arithmetic.
 *
 * <p>The hot path (normaliser, engine) only ever carries yyyymmdd ints. Conversions to
 * {@link LocalDate} are fine in config loading and tests, not on a per-event path.
 * Epoch-day conversion uses the usual proleptic Gregorian "days from civil" algorithm
 * (same as {@code java.time}, verified against it in the tests).
 */
public final class Dates {

    public static final int NONE = 0;

    private Dates() {
    }

    public static int yyyymmdd(int year, int month, int day) {
        return year * 10_000 + month * 100 + day;
    }

    public static int year(int yyyymmdd) {
        return yyyymmdd / 10_000;
    }

    public static int month(int yyyymmdd) {
        return (yyyymmdd / 100) % 100;
    }

    public static int day(int yyyymmdd) {
        return yyyymmdd % 100;
    }

    public static long toEpochDay(int yyyymmdd) {
        return daysFromCivil(year(yyyymmdd), month(yyyymmdd), day(yyyymmdd));
    }

    public static int fromEpochDay(long epochDay) {
        // civil_from_days, Howard Hinnant
        long z = epochDay + 719_468;
        long era = (z >= 0 ? z : z - 146_096) / 146_097;
        long doe = z - era * 146_097;
        long yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
        long y = yoe + era * 400;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp < 10 ? mp + 3 : mp - 9;
        if (m <= 2) {
            y++;
        }
        return yyyymmdd((int) y, (int) m, (int) d);
    }

    static long daysFromCivil(int year, int month, int day) {
        long y = month <= 2 ? year - 1 : year;
        long era = (y >= 0 ? y : y - 399) / 400;
        long yoe = y - era * 400;
        long mp = month > 2 ? month - 3 : month + 9;
        long doy = (153 * mp + 2) / 5 + day - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146_097 + doe - 719_468;
    }

    public static int addDays(int yyyymmdd, int days) {
        return fromEpochDay(toEpochDay(yyyymmdd) + days);
    }

    /** ISO day of week, 1 = Monday ... 7 = Sunday. */
    public static int dayOfWeek(int yyyymmdd) {
        long epochDay = toEpochDay(yyyymmdd);
        // 1970-01-01 was a Thursday (4)
        return (int) Math.floorMod(epochDay + 3, 7L) + 1;
    }

    public static boolean isWeekend(int yyyymmdd) {
        return dayOfWeek(yyyymmdd) >= 6;
    }

    public static boolean isLeapYear(int year) {
        return (year & 3) == 0 && (year % 100 != 0 || year % 400 == 0);
    }

    public static int lengthOfMonth(int year, int month) {
        switch (month) {
            case 2:
                return isLeapYear(year) ? 29 : 28;
            case 4:
            case 6:
            case 9:
            case 11:
                return 30;
            default:
                return 31;
        }
    }

    public static int lastDayOfMonth(int yyyymmdd) {
        int y = year(yyyymmdd);
        int m = month(yyyymmdd);
        return yyyymmdd(y, m, lengthOfMonth(y, m));
    }

    /**
     * Adds {@code months} calendar months, clamping the day to the month length
     * (Jan 31 + 1M = Feb 28/29). No business-day logic here; see the calendar package.
     */
    public static int addMonths(int yyyymmdd, int months) {
        int y = year(yyyymmdd);
        int m = month(yyyymmdd) - 1 + months;
        y += Math.floorDiv(m, 12);
        m = Math.floorMod(m, 12) + 1;
        int d = Math.min(day(yyyymmdd), lengthOfMonth(y, m));
        return yyyymmdd(y, m, d);
    }

    public static boolean isValid(int yyyymmdd) {
        int y = year(yyyymmdd);
        int m = month(yyyymmdd);
        int d = day(yyyymmdd);
        return y >= 1900 && y <= 9999 && m >= 1 && m <= 12 && d >= 1 && d <= lengthOfMonth(y, m);
    }

    public static int daysBetween(int fromInclusive, int toExclusive) {
        return (int) (toEpochDay(toExclusive) - toEpochDay(fromInclusive));
    }

    public static int from(LocalDate date) {
        return yyyymmdd(date.getYear(), date.getMonthValue(), date.getDayOfMonth());
    }

    public static LocalDate toLocalDate(int yyyymmdd) {
        return LocalDate.of(year(yyyymmdd), month(yyyymmdd), day(yyyymmdd));
    }

    public static DayOfWeek dayOfWeekEnum(int yyyymmdd) {
        return DayOfWeek.of(dayOfWeek(yyyymmdd));
    }

    /** Parses "2026-12-04" or "20261204". */
    public static int parse(CharSequence s) {
        int len = s.length();
        if (len == 8) {
            return checkValid(parseDigits(s, 0, 8), s);
        }
        if (len == 10 && s.charAt(4) == '-' && s.charAt(7) == '-') {
            int d = yyyymmdd(parseDigits(s, 0, 4), parseDigits(s, 5, 7), parseDigits(s, 8, 10));
            return checkValid(d, s);
        }
        throw new IllegalArgumentException("not a date: '" + s + "'");
    }

    private static int checkValid(int d, CharSequence s) {
        if (!isValid(d)) {
            throw new IllegalArgumentException("not a valid date: '" + s + "'");
        }
        return d;
    }

    private static int parseDigits(CharSequence s, int from, int to) {
        int v = 0;
        for (int i = from; i < to; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                throw new IllegalArgumentException("not a date: '" + s + "'");
            }
            v = v * 10 + (c - '0');
        }
        return v;
    }

    public static String toIsoString(int yyyymmdd) {
        StringBuilder sb = new StringBuilder(10);
        appendIso(yyyymmdd, sb);
        return sb.toString();
    }

    public static void appendIso(int yyyymmdd, StringBuilder sb) {
        int y = year(yyyymmdd);
        int m = month(yyyymmdd);
        int d = day(yyyymmdd);
        sb.append(y).append('-');
        if (m < 10) {
            sb.append('0');
        }
        sb.append(m).append('-');
        if (d < 10) {
            sb.append('0');
        }
        sb.append(d);
    }
}
