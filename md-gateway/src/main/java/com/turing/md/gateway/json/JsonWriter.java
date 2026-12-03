package com.turing.md.gateway.json;

/**
 * Small streaming JSON writer into a reusable StringBuilder. The gateway writes a lot of books
 * and the shape is fixed, so a hand rolled writer beats a mapper on garbage and on surprises.
 *
 * <p>Commas are handled by the writer: call {@link #name} / value methods in order and it puts
 * separators where they belong. Not thread safe; one per session or per render.
 */
public final class JsonWriter {

    private static final int MAX_DEPTH = 32;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private final StringBuilder sb;
    /** per depth: true once the container has at least one element */
    private final boolean[] hasElem = new boolean[MAX_DEPTH];
    private final boolean[] isObject = new boolean[MAX_DEPTH];
    private int depth = -1;
    private boolean afterName;

    public JsonWriter() {
        this(new StringBuilder(1024));
    }

    public JsonWriter(StringBuilder sb) {
        this.sb = sb;
    }

    public JsonWriter reset() {
        sb.setLength(0);
        depth = -1;
        afterName = false;
        return this;
    }

    private void beforeValue() {
        if (afterName) {
            afterName = false;
            return;
        }
        if (depth >= 0) {
            if (isObject[depth]) {
                throw new IllegalStateException("value inside an object needs a name first");
            }
            if (hasElem[depth]) {
                sb.append(',');
            }
            hasElem[depth] = true;
        } else if (sb.length() > 0) {
            throw new IllegalStateException("only one top level value");
        }
    }

    public JsonWriter beginObject() {
        beforeValue();
        push(true);
        sb.append('{');
        return this;
    }

    public JsonWriter endObject() {
        pop(true);
        sb.append('}');
        return this;
    }

    public JsonWriter beginArray() {
        beforeValue();
        push(false);
        sb.append('[');
        return this;
    }

    public JsonWriter endArray() {
        pop(false);
        sb.append(']');
        return this;
    }

    private void push(boolean object) {
        if (++depth >= MAX_DEPTH) {
            throw new IllegalStateException("too deep");
        }
        hasElem[depth] = false;
        isObject[depth] = object;
    }

    private void pop(boolean object) {
        if (depth < 0 || isObject[depth] != object || afterName) {
            throw new IllegalStateException("unbalanced " + (object ? "object" : "array"));
        }
        depth--;
    }

    public JsonWriter name(String name) {
        if (depth < 0 || !isObject[depth] || afterName) {
            throw new IllegalStateException("name outside an object: " + name);
        }
        if (hasElem[depth]) {
            sb.append(',');
        }
        hasElem[depth] = true;
        string0(name);
        sb.append(':');
        afterName = true;
        return this;
    }

    public JsonWriter value(CharSequence s) {
        beforeValue();
        if (s == null) {
            sb.append("null");
        } else {
            string0(s);
        }
        return this;
    }

    public JsonWriter value(long v) {
        beforeValue();
        sb.append(v);
        return this;
    }

    public JsonWriter value(boolean v) {
        beforeValue();
        sb.append(v);
        return this;
    }

    /** Doubles only for things that are genuinely approximate (latencies, rates). Not prices. */
    public JsonWriter value(double v) {
        beforeValue();
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            sb.append("null");
        } else if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            sb.append((long) v);
        } else {
            sb.append(v);
        }
        return this;
    }

    public JsonWriter nullValue() {
        beforeValue();
        sb.append("null");
        return this;
    }

    /**
     * A scaled long price written as a JSON <em>string</em> ("1.08495"): browsers parse numbers into
     * doubles, and we'd rather the UI never does arithmetic on a rounded price by accident.
     */
    public JsonWriter price(long scaled, int scale) {
        beforeValue();
        sb.append('"');
        appendDecimal(scaled, scale, sb);
        sb.append('"');
        return this;
    }

    /** Already formatted JSON, e.g. a cached fragment. Caller vouches it's valid. */
    public JsonWriter raw(CharSequence json) {
        beforeValue();
        sb.append(json);
        return this;
    }

    // shorthands
    public JsonWriter field(String name, CharSequence v) {
        return name(name).value(v);
    }

    public JsonWriter field(String name, long v) {
        return name(name).value(v);
    }

    public JsonWriter field(String name, boolean v) {
        return name(name).value(v);
    }

    public JsonWriter field(String name, double v) {
        return name(name).value(v);
    }

    static void appendDecimal(long scaled, int scale, StringBuilder out) {
        if (scale == 0) {
            out.append(scaled);
            return;
        }
        boolean neg = scaled < 0;
        String digits = neg ? Long.toString(scaled).substring(1) : Long.toString(scaled);
        if (neg) {
            out.append('-');
        }
        if (digits.length() <= scale) {
            out.append("0.");
            for (int i = digits.length(); i < scale; i++) {
                out.append('0');
            }
            out.append(digits);
        } else {
            out.append(digits, 0, digits.length() - scale).append('.').append(digits, digits.length() - scale, digits.length());
        }
    }

    private void string0(CharSequence s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20 || c == 0x2028 || c == 0x2029) {
                        // control chars, and the two separators that break JSON embedded in JS
                        sb.append("\\u").append(HEX[(c >> 12) & 0xF]).append(HEX[(c >> 8) & 0xF])
                                .append(HEX[(c >> 4) & 0xF]).append(HEX[c & 0xF]);
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }

    public boolean isComplete() {
        return depth == -1 && sb.length() > 0;
    }

    public int length() {
        return sb.length();
    }

    public StringBuilder buffer() {
        return sb;
    }

    @Override
    public String toString() {
        return sb.toString();
    }
}
