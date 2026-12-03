package com.turing.md.replication;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Wire format between a replication source and sink. Every frame: u8 type, i32 payload length,
 * payload. Big endian (DataOutputStream), versioned by the HELLO.
 * <pre>
 *   sink   -&gt; source  HELLO      u16 version, UTF stream, i64 resumeAfter (-1: source's default start)
 *   source -&gt; sink    WELCOME    u16 version
 *   source -&gt; sink    REJECT     UTF reason, then the source closes
 *   source -&gt; sink    DATA       i64 sourcePosition, u16 typeId, message bytes (the schema encoding)
 *   source -&gt; sink    MARK       i64 sourcePosition  (a snapshot cycle starts there)
 *   source -&gt; sink    HEARTBEAT  i64 lastSentPosition, i64 sourceEpochNanos
 *   sink   -&gt; source  ACK        i64 lastAppliedPosition
 * </pre>
 * Messages are forwarded as encoded by the schema: the sink republishes exactly the bytes the
 * source stored, which is what keeps a replica replayable byte-for-byte.
 */
final class Frames {

    static final int VERSION = 1;

    static final byte HELLO = 1;
    static final byte WELCOME = 2;
    static final byte REJECT = 3;
    static final byte DATA = 4;
    static final byte MARK = 5;
    static final byte HEARTBEAT = 6;
    static final byte ACK = 7;

    /** Nothing legitimate comes close: a single md message is a few KB at most. */
    static final int MAX_PAYLOAD = 4 * 1024 * 1024;

    private Frames() {
    }

    /** A decoded frame header; payload is read by the caller. */
    record Header(byte type, int length) {
    }

    static Header readHeader(DataInputStream in) throws IOException {
        int t = in.read();
        if (t < 0) {
            throw new EOFException("peer closed");
        }
        int len = in.readInt();
        if (len < 0 || len > MAX_PAYLOAD) {
            throw new IOException("bad frame length " + len + " for type " + t);
        }
        return new Header((byte) t, len);
    }

    static void hello(DataOutputStream out, String stream, long resumeAfter) throws IOException {
        byte[] s = stream.getBytes(StandardCharsets.UTF_8);
        out.writeByte(HELLO);
        out.writeInt(2 + 2 + s.length + 8);
        out.writeShort(VERSION);
        out.writeShort(s.length);
        out.write(s);
        out.writeLong(resumeAfter);
    }

    static void welcome(DataOutputStream out) throws IOException {
        out.writeByte(WELCOME);
        out.writeInt(2);
        out.writeShort(VERSION);
    }

    static void reject(DataOutputStream out, String reason) throws IOException {
        byte[] r = reason.getBytes(StandardCharsets.UTF_8);
        out.writeByte(REJECT);
        out.writeInt(2 + r.length);
        out.writeShort(r.length);
        out.write(r);
    }

    static void data(DataOutputStream out, long position, int typeId, byte[] bytes, int len) throws IOException {
        out.writeByte(DATA);
        out.writeInt(8 + 2 + len);
        out.writeLong(position);
        out.writeShort(typeId);
        out.write(bytes, 0, len);
    }

    static void mark(DataOutputStream out, long position) throws IOException {
        out.writeByte(MARK);
        out.writeInt(8);
        out.writeLong(position);
    }

    static void heartbeat(DataOutputStream out, long lastSent, long epochNanos) throws IOException {
        out.writeByte(HEARTBEAT);
        out.writeInt(16);
        out.writeLong(lastSent);
        out.writeLong(epochNanos);
    }

    static void ack(DataOutputStream out, long lastApplied) throws IOException {
        out.writeByte(ACK);
        out.writeInt(8);
        out.writeLong(lastApplied);
    }

    static String readString(DataInputStream in) throws IOException {
        int n = in.readUnsignedShort();
        byte[] b = new byte[n];
        in.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }
}
