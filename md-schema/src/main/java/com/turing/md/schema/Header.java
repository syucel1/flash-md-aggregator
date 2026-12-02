package com.turing.md.schema;

import com.turing.md.common.InstrumentKey;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * Common header of every md.normalised event (design doc 01 §4.1).
 *
 * <p>Three timestamps travel with every event: venue time (if the venue sends one), our receive
 * time in the adapter, and the time the normaliser published it. Staleness is always measured
 * from tsRecv (our clock), never from venue time.
 */
public final class Header {

    static final int ENCODED_LENGTH = 2 + 4 + 8 + 8 + 8 + 8 + 8 + 8 + 2 + 1;

    private int venueId;
    private int sourceId;
    private long instrument;
    private long venueSeq;
    private long adapterSeq;
    private long tsVenue;
    private long tsRecv;
    private long tsNorm;
    private int flags;
    private byte attrs;

    public void encode(BinaryOut out) {
        out.writeShort(venueId);
        out.writeInt(sourceId);
        out.writeLong(instrument);
        out.writeLong(venueSeq);
        out.writeLong(adapterSeq);
        out.writeLong(tsVenue);
        out.writeLong(tsRecv);
        out.writeLong(tsNorm);
        out.writeShort(flags);
        out.writeByte(attrs);
    }

    public void decode(BinaryIn in) {
        venueId = in.readUnsignedShort();
        sourceId = in.readInt();
        instrument = in.readLong();
        venueSeq = in.readLong();
        adapterSeq = in.readLong();
        tsVenue = in.readLong();
        tsRecv = in.readLong();
        tsNorm = in.readLong();
        flags = in.readUnsignedShort();
        attrs = in.readByte();
    }

    public void reset() {
        venueId = 0;
        sourceId = 0;
        instrument = InstrumentKey.NONE;
        venueSeq = 0;
        adapterSeq = 0;
        tsVenue = 0;
        tsRecv = 0;
        tsNorm = 0;
        flags = 0;
        attrs = 0;
    }

    public void copyFrom(Header other) {
        venueId = other.venueId;
        sourceId = other.sourceId;
        instrument = other.instrument;
        venueSeq = other.venueSeq;
        adapterSeq = other.adapterSeq;
        tsVenue = other.tsVenue;
        tsRecv = other.tsRecv;
        tsNorm = other.tsNorm;
        flags = other.flags;
        attrs = other.attrs;
    }

    public int venueId() {
        return venueId;
    }

    public Header venueId(int v) {
        this.venueId = v;
        return this;
    }

    public int sourceId() {
        return sourceId;
    }

    public Header sourceId(int v) {
        this.sourceId = v;
        return this;
    }

    public long instrument() {
        return instrument;
    }

    public Header instrument(long v) {
        this.instrument = v;
        return this;
    }

    public long venueSeq() {
        return venueSeq;
    }

    public Header venueSeq(long v) {
        this.venueSeq = v;
        return this;
    }

    public long adapterSeq() {
        return adapterSeq;
    }

    public Header adapterSeq(long v) {
        this.adapterSeq = v;
        return this;
    }

    public long tsVenue() {
        return tsVenue;
    }

    public Header tsVenue(long v) {
        this.tsVenue = v;
        return this;
    }

    public long tsRecv() {
        return tsRecv;
    }

    public Header tsRecv(long v) {
        this.tsRecv = v;
        return this;
    }

    public long tsNorm() {
        return tsNorm;
    }

    public Header tsNorm(long v) {
        this.tsNorm = v;
        return this;
    }

    public int flags() {
        return flags;
    }

    public Header flags(int v) {
        this.flags = v;
        return this;
    }

    public Header addFlags(int bits) {
        this.flags |= bits;
        return this;
    }

    public boolean hasFlag(int bit) {
        return (flags & bit) != 0;
    }

    public byte attrs() {
        return attrs;
    }

    public Header attrs(byte v) {
        this.attrs = v;
        return this;
    }

    @Override
    public String toString() {
        return "venue=" + venueId + " src=" + Integer.toHexString(sourceId) + " instr=" + InstrumentKey.toString(instrument)
                + " vseq=" + venueSeq + " aseq=" + adapterSeq + " recv=" + tsRecv + " flags=" + Integer.toBinaryString(flags);
    }
}
