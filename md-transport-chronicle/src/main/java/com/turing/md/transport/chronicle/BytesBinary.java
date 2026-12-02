package com.turing.md.transport.chronicle;

import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;
import net.openhft.chronicle.bytes.Bytes;

/**
 * Adapts Chronicle {@link Bytes} to our codec interfaces. One instance per publisher/subscriber,
 * re-pointed at the current document's bytes each time ({@link #wrap}), so no allocation.
 * Chronicle Bytes are native order, i.e. little endian on every box we run on, same as
 * ByteArrayBuffer.
 */
final class BytesBinary implements BinaryOut, BinaryIn {

    private Bytes<?> bytes;

    BytesBinary wrap(Bytes<?> b) {
        this.bytes = b;
        return this;
    }

    @Override
    public void writeByte(int v) {
        bytes.writeByte((byte) v);
    }

    @Override
    public void writeShort(int v) {
        bytes.writeShort((short) v);
    }

    @Override
    public void writeInt(int v) {
        bytes.writeInt(v);
    }

    @Override
    public void writeLong(long v) {
        bytes.writeLong(v);
    }

    @Override
    public byte readByte() {
        return bytes.readByte();
    }

    @Override
    public short readShort() {
        return bytes.readShort();
    }

    @Override
    public int readInt() {
        return bytes.readInt();
    }

    @Override
    public long readLong() {
        return bytes.readLong();
    }

    @Override
    public long remaining() {
        return bytes.readRemaining();
    }

    @Override
    public void skip(long n) {
        bytes.readSkip(n);
    }
}
