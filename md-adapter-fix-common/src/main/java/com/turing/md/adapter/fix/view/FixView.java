package com.turing.md.adapter.fix.view;

/**
 * Read-only view of a FIX message or repeating group instance.
 *
 * <p>Venue decoding is written against this rather than QuickFIX/J's {@code Message} so it can be
 * unit tested with plain tag=value text ({@link TagValueMessage}) and so the decoders don't care
 * which FIX engine sits underneath (QuickFIX/J today, maybe Chronicle FIX / Artio later, see
 * design doc 00 §8). {@link QfjFixView} adapts QuickFIX/J messages.
 */
public interface FixView {

    /** 35 MsgType. */
    String msgType();

    boolean isSet(int tag);

    /** @throws FixFieldMissing if the tag isn't there */
    String getString(int tag);

    default String getString(int tag, String def) {
        return isSet(tag) ? getString(tag) : def;
    }

    default int getInt(int tag) {
        String s = getString(tag);
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            throw new FixFieldMissing(tag, "not an int: '" + s + "'");
        }
    }

    default int getInt(int tag, int def) {
        return isSet(tag) ? getInt(tag) : def;
    }

    default char getChar(int tag) {
        String s = getString(tag);
        if (s.length() != 1) {
            throw new FixFieldMissing(tag, "not a char: '" + s + "'");
        }
        return s.charAt(0);
    }

    default char getChar(int tag, char def) {
        return isSet(tag) ? getChar(tag) : def;
    }

    /** 34 MsgSeqNum from the header, 0 if absent (e.g. a group view). */
    int msgSeqNum();

    /** 52 SendingTime as epoch nanos, 0 if absent or unparsable. */
    long sendingTimeNanos();

    /** Number of instances of the repeating group started by {@code countTag}, 0 if absent. */
    int groupCount(int countTag);

    /** Instance {@code index} (0 based) of the group started by {@code countTag}. */
    FixView group(int countTag, int index);
}
