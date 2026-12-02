package com.turing.md.schema.io;

/** Counterpart of {@link BinaryOut}. */
public interface BinaryIn {

    byte readByte();

    short readShort();

    int readInt();

    long readLong();

    /** Bytes left to read; used by readers to tolerate fields appended by newer writers. */
    long remaining();

    default boolean readBoolean() {
        return readByte() != 0;
    }

    default int readUnsignedShort() {
        return readShort() & 0xFFFF;
    }

    /** Reads a string written by {@link BinaryOut#writeAscii} into {@code into} (cleared first). */
    default void readAscii(StringBuilder into) {
        into.setLength(0);
        int lenght = readUnsignedShort();
        for (int i = 0; i < lenght; i++) {
            into.append((char) (readByte() & 0x7F));
        }
    }

    default void skip(long n) {
        for (long i = 0; i < n; i++) {
            readByte();
        }
    }
}
