package com.turing.md.schema.raw;

import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/** Session level events from an adapter; the normaliser turns them into SourceStatus. */
public final class RawSessionEvent implements MdMessage {

    public enum Type {
        LOGON,
        LOGOUT,
        /** Venue sequence gap: distrust the book until the next snapshot. */
        GAP_DETECTED,
        /** Fresh snapshot received after a gap. */
        RECOVERED,
        HEARTBEAT,
        /** Adapter is alive but the venue stopped sending (no heartbeats). */
        VENUE_SILENT;

        private static final Type[] VALUES = values();

        static Type fromCode(int c) {
            return VALUES[c];
        }
    }

    private int venueId;
    private long adapterSeq;
    private long tsRecv;
    private Type type = Type.HEARTBEAT;
    private final StringBuilder lpName = new StringBuilder(16);
    private final StringBuilder text = new StringBuilder(64);

    @Override
    public int typeId() {
        return MessageTypes.RAW_SESSION_EVENT;
    }

    @Override
    public int schemaVersion() {
        return 1;
    }

    @Override
    public void encode(BinaryOut out) {
        out.writeByte(schemaVersion());
        out.writeShort(venueId);
        out.writeLong(adapterSeq);
        out.writeLong(tsRecv);
        out.writeByte(type.ordinal());
        out.writeAscii(lpName);
        out.writeAscii(text);
    }

    @Override
    public void decode(BinaryIn in) {
        in.readByte();
        venueId = in.readUnsignedShort();
        adapterSeq = in.readLong();
        tsRecv = in.readLong();
        type = Type.fromCode(in.readByte());
        in.readAscii(lpName);
        in.readAscii(text);
        long left = in.remaining();
        if (left > 0) {
            in.skip(left);
        }
    }

    @Override
    public void reset() {
        venueId = 0;
        adapterSeq = 0;
        tsRecv = 0;
        type = Type.HEARTBEAT;
        lpName.setLength(0);
        text.setLength(0);
    }

    public int venueId() {
        return venueId;
    }

    public RawSessionEvent venueId(int v) {
        venueId = v;
        return this;
    }

    public long adapterSeq() {
        return adapterSeq;
    }

    public RawSessionEvent adapterSeq(long v) {
        adapterSeq = v;
        return this;
    }

    public long tsRecv() {
        return tsRecv;
    }

    public RawSessionEvent tsRecv(long v) {
        tsRecv = v;
        return this;
    }

    public Type type() {
        return type;
    }

    public RawSessionEvent type(Type t) {
        type = t;
        return this;
    }

    /** Empty = applies to every source of the venue. */
    public CharSequence lpName() {
        return lpName;
    }

    public RawSessionEvent lpName(CharSequence s) {
        lpName.setLength(0);
        if (s != null) {
            lpName.append(s);
        }
        return this;
    }

    public CharSequence text() {
        return text;
    }

    public RawSessionEvent text(CharSequence s) {
        text.setLength(0);
        if (s != null) {
            text.append(s);
        }
        return this;
    }

    @Override
    public String toString() {
        return "RawSessionEvent[venue=" + venueId + " aseq=" + adapterSeq + " " + type + " '" + text + "']";
    }
}
