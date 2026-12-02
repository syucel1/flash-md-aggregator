package com.turing.md.common;

public enum Firmness {
    FIRM(0),
    /** LP may reject after seeing the order. */
    LAST_LOOK(1);

    private final int code;

    Firmness(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static Firmness fromCode(int code) {
        return code == 1 ? LAST_LOOK : FIRM;
    }
}
