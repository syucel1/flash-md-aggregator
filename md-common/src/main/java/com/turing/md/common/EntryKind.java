package com.turing.md.common;

/** What a book entry represents on the venue feed. */
public enum EntryKind {
    /** Market-by-price level. entryId == price. */
    LEVEL(0),
    /** Market-by-order. entryId == venue order id. */
    ORDER(1),
    /** Rung of a streamed (usually full amount) quote ladder. */
    QUOTE(2);

    private static final EntryKind[] BY_CODE = values();

    private final int code;

    EntryKind(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static EntryKind fromCode(int code) {
        if (code < 0 || code >= BY_CODE.length) {
            throw new IllegalArgumentException("unknown entry kind " + code);
        }
        return BY_CODE[code];
    }
}
