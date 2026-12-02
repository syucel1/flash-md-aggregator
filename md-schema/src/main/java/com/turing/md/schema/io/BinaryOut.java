package com.turing.md.schema.io;

/**
 * Minimal binary writer the codecs talk to. Little endian everywhere.
 *
 * <p>Implementations: {@link ByteArrayBuffer} (tests, in-memory transport) and the Chronicle
 * Bytes adapter in md-transport-chronicle. An SBE/Agrona buffer adapter can be added later
 * without touching any message class.
 */
public interface BinaryOut {

    void writeByte(int v);

    void writeShort(int v);

    void writeInt(int v);

    void writeLong(long v);

    default void writeBoolean(boolean v) {
        writeByte(v ? 1 : 0);
    }

    /**
     * Writes an ASCII string as an unsigned-short length followed by the bytes.
     * Non-ASCII chars are replaced with '?' (venue reason texts are the only free text we carry).
     */
    default void writeAscii(CharSequence s) {
        int len = s == null ? 0 : Math.min(s.length(), 0xFFFF);
        writeShort(len);
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            writeByte(c < 128 ? c : '?');
        }
    }
}
