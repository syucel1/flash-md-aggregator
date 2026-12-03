package com.turing.md.schema.io;

import java.util.Arrays;

/**
 * Growable heap buffer implementing both {@link BinaryOut} and {@link BinaryIn}.
 * Separate write and read positions; little endian.
 */
public final class ByteArrayBuffer implements BinaryOut, BinaryIn {

    private byte[] data;
    private int writePos;
    private int readPos;
    private int readLimit = -1;

    public ByteArrayBuffer() {
        this(256);
    }

    public ByteArrayBuffer(int initialCapacity) {
        data = new byte[Math.max(16, initialCapacity)];
    }

    /** Wraps existing bytes for reading. */
    public static ByteArrayBuffer wrap(byte[] bytes) {
        ByteArrayBuffer b = new ByteArrayBuffer(bytes.length);
        System.arraycopy(bytes, 0, b.data, 0, bytes.length);
        b.writePos = bytes.length;
        return b;
    }

    private void ensure(int extra) {
        int need = writePos + extra;
        if (need > data.length) {
            data = Arrays.copyOf(data, Math.max(need, data.length << 1));
        }
    }

    @Override
    public void writeByte(int v) {
        ensure(1);
        data[writePos++] = (byte) v;
    }

    @Override
    public void writeShort(int v) {
        ensure(2);
        data[writePos++] = (byte) v;
        data[writePos++] = (byte) (v >>> 8);
    }

    @Override
    public void writeInt(int v) {
        ensure(4);
        for (int i = 0; i < 4; i++) {
            data[writePos++] = (byte) (v >>> (8 * i));
        }
    }

    @Override
    public void writeLong(long v) {
        ensure(8);
        for (int i = 0; i < 8; i++) {
            data[writePos++] = (byte) (v >>> (8 * i));
        }
    }

    private int limit() {
        return readLimit >= 0 ? readLimit : writePos;
    }

    private void checkRead(int n) {
        if (readPos + n > limit()) {
            throw new IllegalStateException("buffer underflow: need " + n + " bytes at " + readPos + ", limit " + limit());
        }
    }

    @Override
    public byte readByte() {
        checkRead(1);
        return data[readPos++];
    }

    @Override
    public short readShort() {
        checkRead(2);
        int v = (data[readPos++] & 0xFF) | ((data[readPos++] & 0xFF) << 8);
        return (short) v;
    }

    @Override
    public int readInt() {
        checkRead(4);
        int v = 0;
        for (int i = 0; i < 4; i++) {
            v |= (data[readPos++] & 0xFF) << (8 * i);
        }
        return v;
    }

    @Override
    public long readLong() {
        checkRead(8);
        long v = 0;
        for (int i = 0; i < 8; i++) {
            v |= (data[readPos++] & 0xFFL) << (8 * i);
        }
        return v;
    }

    @Override
    public long remaining() {
        return limit() - readPos;
    }

    /** Restricts reads to {@code [from, to)}; used when several frames sit in one buffer. */
    public void readWindow(int from, int to) {
        if (from < 0 || to > writePos || from > to) {
            throw new IllegalArgumentException("bad window " + from + ".." + to + " (written " + writePos + ")");
        }
        readPos = from;
        readLimit = to;
    }

    public void clearReadWindow() {
        readLimit = -1;
    }

    public void clear() {
        writePos = 0;
        readPos = 0;
        readLimit = -1;
    }

    public void rewindRead() {
        readPos = 0;
    }

    public int writePosition() {
        return writePos;
    }

    public int readPosition() {
        return readPos;
    }

    /** Appends raw bytes, e.g. an encoded message received from elsewhere, for decoding in place. */
    public void writeBytes(byte[] src, int off, int len) {
        ensure(len);
        System.arraycopy(src, off, data, writePos, len);
        writePos += len;
    }

    public byte[] toByteArray() {
        return Arrays.copyOf(data, writePos);
    }

    /** Direct access for transports that copy the written bytes elsewhere. Valid up to {@link #writePosition()}. */
    public byte[] array() {
        return data;
    }
}
