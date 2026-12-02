package com.turing.md.schema.raw;

import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessageTypes;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

import java.util.Arrays;

/**
 * Venue-decoded, <b>not</b> normalised market data, as written by an adapter to raw.&lt;venue&gt;.
 *
 * <p>Symbols and tenors stay as the venue sent them, prices and sizes stay as decimal
 * mantissa/exponent pairs. All interpretation (which pair, which value date, what scale, what
 * liquidity type) is the normaliser's job, so re-normalising recorded raw data after a fix gives
 * a different answer without reconnecting to the venue (design doc 02 §2).
 */
public final class RawMdEvent implements MdMessage {

    public static final int MAX_ENTRIES = 512;

    /** What the venue message was. */
    public enum Kind {
        /** Full refresh of a book (35=W on a book feed). */
        SNAPSHOT,
        /** Incremental update(s) (35=X). */
        INCREMENTAL,
        /** Full replacement of a streamed quote ladder. */
        QUOTE,
        /** Stream withdrawn by the LP / venue. */
        QUOTE_CANCEL,
        /** Venue says the instrument is halted / closed / open again. */
        SECURITY_STATUS;

        private static final Kind[] VALUES = values();

        static Kind fromCode(int c) {
            return VALUES[c];
        }
    }

    private int venueId;
    private long adapterSeq;
    private long venueSeq;
    private long tsVenue;
    private long tsRecv;
    private int flags;
    private Kind kind = Kind.SNAPSHOT;
    private final StringBuilder symbol = new StringBuilder(16);
    private final StringBuilder tenor = new StringBuilder(8);
    private final StringBuilder lpName = new StringBuilder(16);
    private final StringBuilder quoteRef = new StringBuilder(32);
    private int settlDate;
    private int statusCode;
    /** v2: venue quote validity (epoch ns), 0 = none. */
    private long expiryNs;
    // v3: forwards
    private byte priceKind = PRICE_OUTRIGHT;
    private boolean hasSpotRef;
    private long spotRefMantissa;
    private byte spotRefExponent;

    // entry group
    private int entryCount;
    private byte[] action = new byte[16];
    private byte[] side = new byte[16];
    private long[] entryId = new long[16];
    private long[] priceMantissa = new long[16];
    private byte[] priceExponent = new byte[16];
    private long[] sizeMantissa = new long[16];
    private byte[] sizeExponent = new byte[16];
    private int[] position = new int[16];

    @Override
    public int typeId() {
        return MessageTypes.RAW_MD_EVENT;
    }

    @Override
    public int schemaVersion() {
        return 3;
    }

    /** What entry prices are: outright prices, or forward points in pips (design doc 01 §5). */
    public static final byte PRICE_OUTRIGHT = 0;
    public static final byte PRICE_POINTS = 1;

    /** Appends an entry. Side: 0 bid, 1 ask. Action: 0 new, 1 change, 2 delete (FIX 279). */
    public RawMdEvent addEntry(int act, int sd, long id, long pxMantissa, int pxExponent, long szMantissa, int szExponent, int pos) {
        if (entryCount == MAX_ENTRIES) {
            throw new IllegalStateException("too many entries, max " + MAX_ENTRIES);
        }
        ensure(entryCount + 1);
        int i = entryCount++;
        action[i] = (byte) act;
        side[i] = (byte) sd;
        entryId[i] = id;
        priceMantissa[i] = pxMantissa;
        priceExponent[i] = (byte) pxExponent;
        sizeMantissa[i] = szMantissa;
        sizeExponent[i] = (byte) szExponent;
        position[i] = pos;
        return this;
    }

    private void ensure(int n) {
        if (action.length < n) {
            int cap = Math.max(n, action.length << 1);
            action = Arrays.copyOf(action, cap);
            side = Arrays.copyOf(side, cap);
            entryId = Arrays.copyOf(entryId, cap);
            priceMantissa = Arrays.copyOf(priceMantissa, cap);
            priceExponent = Arrays.copyOf(priceExponent, cap);
            sizeMantissa = Arrays.copyOf(sizeMantissa, cap);
            sizeExponent = Arrays.copyOf(sizeExponent, cap);
            position = Arrays.copyOf(position, cap);
        }
    }

    @Override
    public void encode(BinaryOut out) {
        out.writeByte(schemaVersion());
        out.writeShort(venueId);
        out.writeLong(adapterSeq);
        out.writeLong(venueSeq);
        out.writeLong(tsVenue);
        out.writeLong(tsRecv);
        out.writeShort(flags);
        out.writeByte(kind.ordinal());
        out.writeAscii(symbol);
        out.writeAscii(tenor);
        out.writeAscii(lpName);
        out.writeAscii(quoteRef);
        out.writeInt(settlDate);
        out.writeInt(statusCode);
        out.writeShort(entryCount);
        for (int i = 0; i < entryCount; i++) {
            out.writeByte(action[i]);
            out.writeByte(side[i]);
            out.writeLong(entryId[i]);
            out.writeLong(priceMantissa[i]);
            out.writeByte(priceExponent[i]);
            out.writeLong(sizeMantissa[i]);
            out.writeByte(sizeExponent[i]);
            out.writeInt(position[i]);
        }
        out.writeLong(expiryNs);
        out.writeByte(priceKind);
        out.writeByte(hasSpotRef ? 1 : 0);
        out.writeLong(spotRefMantissa);
        out.writeByte(spotRefExponent);
    }

    @Override
    public void decode(BinaryIn in) {
        int version = in.readByte();
        if (version < 1) {
            throw new IllegalStateException("RawMdEvent: bad schema version " + version);
        }
        venueId = in.readUnsignedShort();
        adapterSeq = in.readLong();
        venueSeq = in.readLong();
        tsVenue = in.readLong();
        tsRecv = in.readLong();
        flags = in.readUnsignedShort();
        kind = Kind.fromCode(in.readByte());
        in.readAscii(symbol);
        in.readAscii(tenor);
        in.readAscii(lpName);
        in.readAscii(quoteRef);
        settlDate = in.readInt();
        statusCode = in.readInt();
        int n = in.readUnsignedShort();
        if (n > MAX_ENTRIES) {
            throw new IllegalStateException("RawMdEvent: " + n + " entries > " + MAX_ENTRIES);
        }
        ensure(n);
        for (int i = 0; i < n; i++) {
            action[i] = in.readByte();
            side[i] = in.readByte();
            entryId[i] = in.readLong();
            priceMantissa[i] = in.readLong();
            priceExponent[i] = in.readByte();
            sizeMantissa[i] = in.readLong();
            sizeExponent[i] = in.readByte();
            position[i] = in.readInt();
        }
        entryCount = n;
        expiryNs = version >= 2 && in.remaining() >= 8 ? in.readLong() : 0;
        if (version >= 3 && in.remaining() >= 11) {
            priceKind = in.readByte();
            hasSpotRef = in.readByte() != 0;
            spotRefMantissa = in.readLong();
            spotRefExponent = in.readByte();
        } else {
            priceKind = PRICE_OUTRIGHT;
            hasSpotRef = false;
            spotRefMantissa = 0;
            spotRefExponent = 0;
        }
        long left = in.remaining();
        if (left > 0) {
            in.skip(left);
        }
    }

    @Override
    public void reset() {
        venueId = 0;
        adapterSeq = 0;
        venueSeq = 0;
        tsVenue = 0;
        tsRecv = 0;
        flags = 0;
        kind = Kind.SNAPSHOT;
        symbol.setLength(0);
        tenor.setLength(0);
        lpName.setLength(0);
        quoteRef.setLength(0);
        settlDate = 0;
        statusCode = 0;
        expiryNs = 0;
        entryCount = 0;
        priceKind = PRICE_OUTRIGHT;
        hasSpotRef = false;
        spotRefMantissa = 0;
        spotRefExponent = 0;
    }

    // ---- accessors (fluent setters return this so adapters can fill in one expression)

    public int venueId() {
        return venueId;
    }

    public RawMdEvent venueId(int v) {
        venueId = v;
        return this;
    }

    public long adapterSeq() {
        return adapterSeq;
    }

    public RawMdEvent adapterSeq(long v) {
        adapterSeq = v;
        return this;
    }

    public long venueSeq() {
        return venueSeq;
    }

    public RawMdEvent venueSeq(long v) {
        venueSeq = v;
        return this;
    }

    public long tsVenue() {
        return tsVenue;
    }

    public RawMdEvent tsVenue(long v) {
        tsVenue = v;
        return this;
    }

    public long tsRecv() {
        return tsRecv;
    }

    public RawMdEvent tsRecv(long v) {
        tsRecv = v;
        return this;
    }

    public int flags() {
        return flags;
    }

    public RawMdEvent flags(int v) {
        flags = v;
        return this;
    }

    public Kind kind() {
        return kind;
    }

    public RawMdEvent kind(Kind k) {
        kind = k;
        return this;
    }

    public CharSequence symbol() {
        return symbol;
    }

    public RawMdEvent symbol(CharSequence s) {
        symbol.setLength(0);
        symbol.append(s);
        return this;
    }

    public CharSequence tenor() {
        return tenor;
    }

    public RawMdEvent tenor(CharSequence s) {
        tenor.setLength(0);
        if (s != null) {
            tenor.append(s);
        }
        return this;
    }

    public CharSequence lpName() {
        return lpName;
    }

    public RawMdEvent lpName(CharSequence s) {
        lpName.setLength(0);
        if (s != null) {
            lpName.append(s);
        }
        return this;
    }

    public CharSequence quoteRef() {
        return quoteRef;
    }

    public RawMdEvent quoteRef(CharSequence s) {
        quoteRef.setLength(0);
        if (s != null) {
            quoteRef.append(s);
        }
        return this;
    }

    /** Venue supplied settlement date (yyyymmdd), 0 if none. */
    public int settlDate() {
        return settlDate;
    }

    public RawMdEvent settlDate(int v) {
        settlDate = v;
        return this;
    }

    public int statusCode() {
        return statusCode;
    }

    public RawMdEvent statusCode(int v) {
        statusCode = v;
        return this;
    }

    public byte priceKind() {
        return priceKind;
    }

    /** Entries are forward points in pips, not outright prices. */
    public boolean isPoints() {
        return priceKind == PRICE_POINTS;
    }

    public RawMdEvent priceKind(byte v) {
        if (v != PRICE_OUTRIGHT && v != PRICE_POINTS) {
            throw new IllegalArgumentException("price kind " + v);
        }
        priceKind = v;
        return this;
    }

    /** The spot rate the venue built (or would build) the outright from, if it sent one. */
    public boolean hasSpotRef() {
        return hasSpotRef;
    }

    public long spotRefMantissa() {
        return spotRefMantissa;
    }

    public int spotRefExponent() {
        return spotRefExponent;
    }

    public RawMdEvent spotRef(long mantissa, int exponent) {
        hasSpotRef = true;
        spotRefMantissa = mantissa;
        spotRefExponent = (byte) exponent;
        return this;
    }

    public long expiryNs() {
        return expiryNs;
    }

    public RawMdEvent expiryNs(long v) {
        expiryNs = v;
        return this;
    }

    public int entryCount() {
        return entryCount;
    }

    public int action(int i) {
        return action[i];
    }

    public int side(int i) {
        return side[i];
    }

    public long entryId(int i) {
        return entryId[i];
    }

    public long priceMantissa(int i) {
        return priceMantissa[i];
    }

    public int priceExponent(int i) {
        return priceExponent[i];
    }

    public long sizeMantissa(int i) {
        return sizeMantissa[i];
    }

    public int sizeExponent(int i) {
        return sizeExponent[i];
    }

    public int position(int i) {
        return position[i];
    }

    @Override
    public String toString() {
        return "RawMdEvent[venue=" + venueId + " aseq=" + adapterSeq + " vseq=" + venueSeq + " " + kind + " " + symbol
                + (tenor.length() > 0 ? " " + tenor : "") + (lpName.length() > 0 ? " lp=" + lpName : "") + " entries=" + entryCount + "]";
    }
}
