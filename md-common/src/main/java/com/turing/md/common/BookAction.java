package com.turing.md.common;

/** Incremental book action, mirrors FIX MDUpdateAction (279) 0/1/2. */
public enum BookAction {
    NEW(0),
    CHANGE(1),
    DELETE(2);

    private static final BookAction[] BY_CODE = values();

    private final int code;

    BookAction(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }

    public static BookAction fromCode(int code) {
        if (code < 0 || code >= BY_CODE.length) {
            throw new IllegalArgumentException("unknown book action " + code);
        }
        return BY_CODE[code];
    }
}
