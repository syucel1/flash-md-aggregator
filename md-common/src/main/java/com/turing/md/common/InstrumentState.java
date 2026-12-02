package com.turing.md.common;

public enum InstrumentState {
    OPEN(0),
    HALTED(1),
    CLOSED(2);

    private static final InstrumentState[] BY_CODE = values();

    private final int code;

    InstrumentState(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static InstrumentState fromCode(int code) {
        if (code < 0 || code >= BY_CODE.length) {
            throw new IllegalArgumentException("unknown instrument state " + code);
        }
        return BY_CODE[code];
    }
}
