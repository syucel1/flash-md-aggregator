package com.turing.md.common;

/**
 * Liquidity attributes packed in one byte so they ride along with every event / contribution
 * without a separate object.
 *
 * <pre>
 *  bit 0     liquidity type   0 = sweepable, 1 = full amount
 *  bit 1     firmness         0 = firm, 1 = last look
 *  bits 2-3  entry kind       0 = level, 1 = order, 2 = quote
 *  bit 4     indicative       non-dealable
 *  bit 5     off market       flagged by the normaliser's off-market filter
 *  bit 6     duplicate        (engine output only) same LP counted through another venue,
 *                             this contribution adds nothing to effective size
 * </pre>
 */
public final class LiquidityAttrs {

    public static final int FULL_AMOUNT_BIT = 1;
    public static final int LAST_LOOK_BIT = 1 << 1;
    public static final int ENTRY_KIND_SHIFT = 2;
    public static final int ENTRY_KIND_MASK = 0b11 << ENTRY_KIND_SHIFT;
    public static final int INDICATIVE_BIT = 1 << 4;
    public static final int OFF_MARKET_BIT = 1 << 5;
    public static final int DUPLICATE_BIT = 1 << 6;

    private LiquidityAttrs() {
    }

    public static byte of(LiquidityType type, Firmness firmness, EntryKind kind) {
        int v = type.code() | (firmness.code() << 1) | (kind.code() << ENTRY_KIND_SHIFT);
        return (byte) v;
    }

    public static LiquidityType liquidityType(byte attrs) {
        return (attrs & FULL_AMOUNT_BIT) != 0 ? LiquidityType.FULL_AMOUNT : LiquidityType.SWEEPABLE;
    }

    public static boolean isFullAmount(byte attrs) {
        return (attrs & FULL_AMOUNT_BIT) != 0;
    }

    public static boolean isSweepable(byte attrs) {
        return (attrs & FULL_AMOUNT_BIT) == 0;
    }

    public static Firmness firmness(byte attrs) {
        return (attrs & LAST_LOOK_BIT) != 0 ? Firmness.LAST_LOOK : Firmness.FIRM;
    }

    public static boolean isFirm(byte attrs) {
        return (attrs & LAST_LOOK_BIT) == 0;
    }

    public static EntryKind entryKind(byte attrs) {
        return EntryKind.fromCode((attrs & ENTRY_KIND_MASK) >>> ENTRY_KIND_SHIFT);
    }

    public static boolean isIndicative(byte attrs) {
        return (attrs & INDICATIVE_BIT) != 0;
    }

    public static boolean isOffMarket(byte attrs) {
        return (attrs & OFF_MARKET_BIT) != 0;
    }

    public static boolean isDuplicate(byte attrs) {
        return (attrs & DUPLICATE_BIT) != 0;
    }

    public static byte withDuplicate(byte attrs, boolean on) {
        return (byte) (on ? attrs | DUPLICATE_BIT : attrs & ~DUPLICATE_BIT);
    }

    public static byte withIndicative(byte attrs, boolean on) {
        return (byte) (on ? attrs | INDICATIVE_BIT : attrs & ~INDICATIVE_BIT);
    }

    public static byte withOffMarket(byte attrs, boolean on) {
        return (byte) (on ? attrs | OFF_MARKET_BIT : attrs & ~OFF_MARKET_BIT);
    }

    /** Compact form for logs: "S/F/L", "FA/LL/Q/IND". */
    public static String toString(byte attrs) {
        StringBuilder sb = new StringBuilder(16);
        sb.append(isFullAmount(attrs) ? "FA" : "S").append('/').append(isFirm(attrs) ? "F" : "LL").append('/');
        switch (entryKind(attrs)) {
            case LEVEL:
                sb.append('L');
                break;
            case ORDER:
                sb.append('O');
                break;
            case QUOTE:
                sb.append('Q');
                break;
            default:
                sb.append('?');
        }
        if (isIndicative(attrs)) {
            sb.append("/IND");
        }
        if (isOffMarket(attrs)) {
            sb.append("/OFF");
        }
        if (isDuplicate(attrs)) {
            sb.append("/DUP");
        }
        return sb.toString();
    }
}
