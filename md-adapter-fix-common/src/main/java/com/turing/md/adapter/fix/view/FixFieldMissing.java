package com.turing.md.adapter.fix.view;

/** A required FIX field is missing or malformed. Unchecked: decoders abandon the message and count it. */
public final class FixFieldMissing extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int tag;

    public FixFieldMissing(int tag) {
        this(tag, "missing");
    }

    public FixFieldMissing(int tag, String what) {
        super("tag " + tag + ": " + what);
        this.tag = tag;
    }

    public int tag() {
        return tag;
    }
}
