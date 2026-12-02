package com.turing.md.common.calendar;

import com.turing.md.common.Currencies;
import com.turing.md.common.Dates;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Calendar per currency.
 *
 * <p>File format (one file per currency, {@code <CCY>.txt}): one date per line, yyyy-mm-dd or
 * yyyymmdd, '#' starts a comment. An optional {@code weekend=FRI,SAT} line changes the weekend.
 *
 * <p>The holiday source is still open (OQ-6). Until then {@code /calendars/*.txt} on the
 * classpath ships sample data for the main currencies; anything not configured falls back to
 * weekends only and shows up in {@link #missing()}.
 */
public final class HolidayCalendars {

    private static final String[] BUNDLED = {"USD", "EUR", "GBP", "CHF", "CAD"};

    private final HolidayCalendar[] byCcy = new HolidayCalendar[1025];
    private final List<Integer> missing = new ArrayList<>();

    public HolidayCalendars add(HolidayCalendar cal) {
        byCcy[cal.currency()] = cal;
        return this;
    }

    /** Never null: unknown currencies get a weekends-only calendar (and are remembered as missing). */
    public HolidayCalendar get(int currency) {
        HolidayCalendar c = byCcy[currency];
        if (c == null) {
            c = HolidayCalendar.weekendsOnly(currency);
            byCcy[currency] = c;
            missing.add(currency);
        }
        return c;
    }

    public List<String> missing() {
        List<String> out = new ArrayList<>();
        for (int c : missing) {
            out.add(Currencies.toAlpha(c));
        }
        return out;
    }

    /** Sample calendars bundled on the classpath. */
    public static HolidayCalendars bundled() {
        HolidayCalendars cals = new HolidayCalendars();
        for (String ccy : BUNDLED) {
            try (InputStream is = HolidayCalendars.class.getResourceAsStream("/calendars/" + ccy + ".txt")) {
                if (is == null) {
                    throw new IllegalStateException("bundled calendar missing: " + ccy);
                }
                cals.add(parse(Currencies.fromAlpha(ccy), new InputStreamReader(is, StandardCharsets.UTF_8)));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return cals;
    }

    /** Loads every {@code <CCY>.txt} in {@code dir}. */
    public static HolidayCalendars fromDirectory(Path dir) {
        HolidayCalendars cals = new HolidayCalendars();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(dir, "*.txt")) {
            for (Path f : files) {
                String name = f.getFileName().toString();
                int ccy = Currencies.fromAlpha(name.substring(0, 3));
                try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                    cals.add(parse(ccy, r));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("loading calendars from " + dir, e);
        }
        return cals;
    }

    static HolidayCalendar parse(int ccy, Reader reader) throws IOException {
        BufferedReader br = new BufferedReader(reader);
        List<Integer> dates = new ArrayList<>();
        int weekendMask = HolidayCalendar.SAT_SUN;
        String line;
        int lineNo = 0;
        while ((line = br.readLine()) != null) {
            lineNo++;
            int hash = line.indexOf('#');
            String t = (hash >= 0 ? line.substring(0, hash) : line).trim();
            if (t.isEmpty()) {
                continue;
            }
            if (t.startsWith("weekend=")) {
                weekendMask = parseWeekend(t.substring("weekend=".length()));
                continue;
            }
            try {
                dates.add(Dates.parse(t));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(Currencies.toAlpha(ccy) + " calendar line " + lineNo + ": " + e.getMessage(), e);
            }
        }
        int[] arr = new int[dates.size()];
        for (int i = 0; i < arr.length; i++) {
            arr[i] = dates.get(i);
        }
        return HolidayCalendar.of(ccy, arr, weekendMask);
    }

    private static int parseWeekend(String s) {
        int mask = 0;
        for (String d : s.split(",")) {
            mask |= 1 << java.time.DayOfWeek.valueOf(expand(d.trim().toUpperCase())).getValue();
        }
        return mask;
    }

    private static String expand(String d) {
        switch (d) {
            case "MON":
                return "MONDAY";
            case "TUE":
                return "TUESDAY";
            case "WED":
                return "WEDNESDAY";
            case "THU":
                return "THURSDAY";
            case "FRI":
                return "FRIDAY";
            case "SAT":
                return "SATURDAY";
            case "SUN":
                return "SUNDAY";
            default:
                return d;
        }
    }
}
