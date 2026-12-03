package com.turing.md.adapter.t360;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ladder rung sizes as configured by humans: "1m, 2.5m, 5m, 10m" or "500k, 1m" or plain numbers.
 * Kept sorted ascending and de-duplicated; a ladder request asks the LPs for exactly these rungs.
 */
public final class QuoteSizes {

    private final long[] sizes;

    private QuoteSizes(long[] sizes) {
        this.sizes = sizes;
    }

    public static QuoteSizes parse(String spec) {
        List<Long> out = new ArrayList<>();
        if (spec != null) {
            for (String part : spec.split(",")) {
                String p = part.trim().toLowerCase(Locale.ROOT);
                if (p.isEmpty()) {
                    continue;
                }
                long mult = 1;
                char last = p.charAt(p.length() - 1);
                if (last == 'k') {
                    mult = 1_000;
                } else if (last == 'm') {
                    mult = 1_000_000;
                } else if (last == 'b') {
                    mult = 1_000_000_000;
                }
                String num = mult == 1 ? p : p.substring(0, p.length() - 1).trim();
                long v;
                try {
                    v = new BigDecimal(num).multiply(BigDecimal.valueOf(mult)).longValueExact();
                } catch (NumberFormatException | ArithmeticException e) {
                    throw new IllegalArgumentException("quote size '" + part.trim() + "' is not a whole amount", e);
                }
                if (v <= 0) {
                    throw new IllegalArgumentException("quote size must be > 0: " + part.trim());
                }
                if (!out.contains(v)) {
                    out.add(v);
                }
            }
        }
        out.sort(null);
        long[] a = new long[out.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = out.get(i);
        }
        return new QuoteSizes(a);
    }

    public int count() {
        return sizes.length;
    }

    public long size(int i) {
        return sizes[i];
    }

    public boolean isEmpty() {
        return sizes.length == 0;
    }

    /** Largest rung, 0 if none. */
    public long max() {
        return sizes.length == 0 ? 0 : sizes[sizes.length - 1];
    }

    /** "1m,2.5m,10m" - for logs and for venues that take the list as one text field. */
    public String format() {
        StringBuilder sb = new StringBuilder();
        for (long s : sizes) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(human(s));
        }
        return sb.toString();
    }

    static String human(long v) {
        if (v % 1_000_000 == 0) {
            return v / 1_000_000 + "m";
        }
        if (v >= 1_000_000) {
            return BigDecimal.valueOf(v).movePointLeft(6).stripTrailingZeros().toPlainString() + "m";
        }
        if (v % 1_000 == 0) {
            return v / 1_000 + "k";
        }
        return Long.toString(v);
    }

    @Override
    public String toString() {
        return format();
    }
}
