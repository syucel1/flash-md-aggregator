package com.turing.md.adapter.fix;

/**
 * Splits FIX decimal text ("1.05312", "2000000", "-0.45") into mantissa + exponent without
 * going through double or BigDecimal. Raw events carry exactly what the venue sent; scaling is
 * the normaliser's call.
 *
 * <p>Mutable, reused by the decoder thread.
 */
public final class DecimalText {

    private long mantissa;
    private int exponent;

    /** Parses {@code s[from, to)}. Trailing zeros after the point are kept (exponent reflects the text). */
    public DecimalText parse(CharSequence s, int from, int to) {
        if (from >= to) {
            throw new NumberFormatException("empty decimal");
        }
        int i = from;
        boolean neg = false;
        if (s.charAt(i) == '-') {
            neg = true;
            i++;
        } else if (s.charAt(i) == '+') {
            i++;
        }
        long m = 0;
        int fracDigits = -1;
        int digits = 0;
        for (; i < to; i++) {
            char c = s.charAt(i);
            if (c == '.') {
                if (fracDigits >= 0) {
                    throw new NumberFormatException("bad decimal '" + s.subSequence(from, to) + "'");
                }
                fracDigits = 0;
                continue;
            }
            if (c < '0' || c > '9') {
                throw new NumberFormatException("bad decimal '" + s.subSequence(from, to) + "'");
            }
            if (++digits > 18) {
                throw new NumberFormatException("too many digits '" + s.subSequence(from, to) + "'");
            }
            m = m * 10 + (c - '0');
            if (fracDigits >= 0) {
                fracDigits++;
            }
        }
        mantissa = neg ? -m : m;
        exponent = fracDigits > 0 ? -fracDigits : 0;
        return this;
    }

    public DecimalText parse(CharSequence s) {
        return parse(s, 0, s.length());
    }

    public long mantissa() {
        return mantissa;
    }

    public int exponent() {
        return exponent;
    }
}
