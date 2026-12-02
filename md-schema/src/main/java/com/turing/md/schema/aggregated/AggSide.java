package com.turing.md.schema.aggregated;

import com.turing.md.common.Prices;
import com.turing.md.common.Quantities;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

import java.util.Arrays;

/**
 * One side of an aggregated book on the wire: levels, each with its per-source composition
 * (design doc 01 §7 / 03 §3.1). Contributions are stored flat; level i owns
 * {@code [contribStart(i), contribStart(i) + contribCount(i))}.
 *
 * <p>In an {@link AggBookUpdate} a level with rawQty == 0 means "level removed".
 *
 * <p>Fill order: {@code beginLevel(...)}, then {@code addContribution(...)} for that level, then the next
 * {@code beginLevel}. That is the order the engine walks its books in anyway.
 */
public final class AggSide {

    public static final int MAX_LEVELS = 256;
    public static final int MAX_CONTRIBUTIONS = 4096;

    private int levelCount;
    private long[] price = new long[32];
    private long[] rawQty = new long[32];
    private long[] effectiveQty = new long[32];
    private long[] sweepableQty = new long[32];
    private long[] firmQty = new long[32];
    private int[] contribStart = new int[32];
    private int[] contribCount = new int[32];

    private int contribTotal;
    private int[] cSourceId = new int[128];
    private long[] cQty = new long[128];
    private long[] cEffQty = new long[128];
    private byte[] cAttrs = new byte[128];
    private long[] cLastUpdateNs = new long[128];
    private int[] cRank = new int[128];

    public int beginLevel(long px, long raw, long effective, long sweepable, long firm) {
        if (levelCount == MAX_LEVELS) {
            throw new IllegalStateException("too many levels, max " + MAX_LEVELS);
        }
        ensureLevels(levelCount + 1);
        int i = levelCount++;
        price[i] = px;
        rawQty[i] = raw;
        effectiveQty[i] = effective;
        sweepableQty[i] = sweepable;
        firmQty[i] = firm;
        contribStart[i] = contribTotal;
        contribCount[i] = 0;
        return i;
    }

    /** Adds a contribution to the level opened by the last {@link #beginLevel}. */
    public void addContribution(int sourceId, long qty, long effQty, byte attrs, long lastUpdateNs, int rank) {
        if (levelCount == 0) {
            throw new IllegalStateException("beginLevel first");
        }
        if (contribTotal == MAX_CONTRIBUTIONS) {
            throw new IllegalStateException("too many contributions, max " + MAX_CONTRIBUTIONS);
        }
        ensureContribs(contribTotal + 1);
        int c = contribTotal++;
        cSourceId[c] = sourceId;
        cQty[c] = qty;
        cEffQty[c] = effQty;
        cAttrs[c] = attrs;
        cLastUpdateNs[c] = lastUpdateNs;
        cRank[c] = rank;
        contribCount[levelCount - 1]++;
    }

    private void ensureLevels(int n) {
        if (price.length < n) {
            int cap = Math.max(n, price.length << 1);
            price = Arrays.copyOf(price, cap);
            rawQty = Arrays.copyOf(rawQty, cap);
            effectiveQty = Arrays.copyOf(effectiveQty, cap);
            sweepableQty = Arrays.copyOf(sweepableQty, cap);
            firmQty = Arrays.copyOf(firmQty, cap);
            contribStart = Arrays.copyOf(contribStart, cap);
            contribCount = Arrays.copyOf(contribCount, cap);
        }
    }

    private void ensureContribs(int n) {
        if (cSourceId.length < n) {
            int cap = Math.max(n, cSourceId.length << 1);
            cSourceId = Arrays.copyOf(cSourceId, cap);
            cQty = Arrays.copyOf(cQty, cap);
            cEffQty = Arrays.copyOf(cEffQty, cap);
            cAttrs = Arrays.copyOf(cAttrs, cap);
            cLastUpdateNs = Arrays.copyOf(cLastUpdateNs, cap);
            cRank = Arrays.copyOf(cRank, cap);
        }
    }

    public void clear() {
        levelCount = 0;
        contribTotal = 0;
    }

    public int levelCount() {
        return levelCount;
    }

    public long price(int level) {
        return price[level];
    }

    public long rawQty(int level) {
        return rawQty[level];
    }

    public long effectiveQty(int level) {
        return effectiveQty[level];
    }

    public long sweepableQty(int level) {
        return sweepableQty[level];
    }

    public long firmQty(int level) {
        return firmQty[level];
    }

    public int contribStart(int level) {
        return contribStart[level];
    }

    public int contribCount(int level) {
        return contribCount[level];
    }

    public int contributionTotal() {
        return contribTotal;
    }

    public int cSourceId(int c) {
        return cSourceId[c];
    }

    public long cQty(int c) {
        return cQty[c];
    }

    public long cEffQty(int c) {
        return cEffQty[c];
    }

    public byte cAttrs(int c) {
        return cAttrs[c];
    }

    public long cLastUpdateNs(int c) {
        return cLastUpdateNs[c];
    }

    public int cRank(int c) {
        return cRank[c];
    }

    void encode(BinaryOut out) {
        out.writeShort(levelCount);
        for (int i = 0; i < levelCount; i++) {
            out.writeLong(price[i]);
            out.writeLong(rawQty[i]);
            out.writeLong(effectiveQty[i]);
            out.writeLong(sweepableQty[i]);
            out.writeLong(firmQty[i]);
            out.writeShort(contribCount[i]);
            int end = contribStart[i] + contribCount[i];
            for (int c = contribStart[i]; c < end; c++) {
                out.writeInt(cSourceId[c]);
                out.writeLong(cQty[c]);
                out.writeLong(cEffQty[c]);
                out.writeByte(cAttrs[c]);
                out.writeLong(cLastUpdateNs[c]);
                out.writeShort(cRank[c]);
            }
        }
    }

    void decode(BinaryIn in) {
        clear();
        int n = in.readUnsignedShort();
        if (n > MAX_LEVELS) {
            throw new IllegalStateException("level count " + n + " > " + MAX_LEVELS);
        }
        for (int i = 0; i < n; i++) {
            beginLevel(in.readLong(), in.readLong(), in.readLong(), in.readLong(), in.readLong());
            int cc = in.readUnsignedShort();
            for (int c = 0; c < cc; c++) {
                int src = in.readInt();
                long q = in.readLong();
                long eq = in.readLong();
                byte attrs = in.readByte();
                long last = in.readLong();
                int rank = in.readUnsignedShort();
                addContribution(src, q, eq, attrs, last, rank);
            }
        }
    }

    public void copyFrom(AggSide o) {
        clear();
        for (int i = 0; i < o.levelCount; i++) {
            beginLevel(o.price[i], o.rawQty[i], o.effectiveQty[i], o.sweepableQty[i], o.firmQty[i]);
            int end = o.contribStart[i] + o.contribCount[i];
            for (int c = o.contribStart[i]; c < end; c++) {
                addContribution(o.cSourceId[c], o.cQty[c], o.cEffQty[c], o.cAttrs[c], o.cLastUpdateNs[c], o.cRank[c]);
            }
        }
    }

    public String toString(int scale) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < levelCount; i++) {
            Prices.append(price[i], scale, sb).append(' ').append(Quantities.toShortString(rawQty[i]))
                    .append('/').append(Quantities.toShortString(effectiveQty[i])).append(" [");
            int end = contribStart[i] + contribCount[i];
            for (int c = contribStart[i]; c < end; c++) {
                if (c > contribStart[i]) {
                    sb.append(", ");
                }
                sb.append(Integer.toHexString(cSourceId[c])).append(':').append(Quantities.toShortString(cQty[c]));
            }
            sb.append("]\n");
        }
        return sb.toString();
    }
}
