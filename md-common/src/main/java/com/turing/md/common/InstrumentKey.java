package com.turing.md.common;

/**
 * Instrument identity packed into a long.
 *
 * <pre>
 *  63              32 31  28 27                      0
 *  +-----------------+------+-------------------------+
 *  |   ccy pair      | prod |   value date yyyymmdd   |
 *  +-----------------+------+-------------------------+
 * </pre>
 *
 * <p>The value date is the <b>resolved settlement date</b>, never the tenor label (design doc 01 §1.1).
 * yyyymmdd keeps the low bits human readable in a debugger: {@code 0x...01352954} is
 * 20261204 once you mask it.
 */
public final class InstrumentKey {

    public static final long NONE = 0L;

    private static final long DATE_MASK = (1L << 28) - 1;

    private InstrumentKey() {
    }

    public static long of(int ccyPair, ProductType product, int valueDate) {
        return of(ccyPair, product.code(), valueDate);
    }

    public static long of(int ccyPair, int productCode, int valueDate) {
        if (valueDate < 19000101 || valueDate > 99991231) {
            throw new IllegalArgumentException("value date must be yyyymmdd: " + valueDate);
        }
        return ((long) ccyPair << 32) | ((long) (productCode & 0xF) << 28) | valueDate;
    }

    public static long spot(int ccyPair, int valueDate) {
        return of(ccyPair, ProductType.SPOT, valueDate);
    }

    public static long outright(int ccyPair, int valueDate) {
        return of(ccyPair, ProductType.OUTRIGHT, valueDate);
    }

    public static int ccyPair(long key) {
        return (int) (key >>> 32);
    }

    public static int productCode(long key) {
        return (int) ((key >>> 28) & 0xF);
    }

    public static ProductType product(long key) {
        return ProductType.fromCode(productCode(key));
    }

    public static int valueDate(long key) {
        return (int) (key & DATE_MASK);
    }

    /** Same pair and product, different value date (used on the trade-date roll). */
    public static long withValueDate(long key, int valueDate) {
        return of(ccyPair(key), productCode(key), valueDate);
    }

    /** "EURUSD.SP.20261204" - the format used in logs, the GUI protocol and test fixtures. */
    public static String toString(long key) {
        if (key == NONE) {
            return "NONE";
        }
        return CcyPair.toString(ccyPair(key)) + '.' + product(key).shortName() + '.' + valueDate(key);
    }

    public static long parse(String s) {
        String[] parts = s.split("\\.");
        if (parts.length != 3) {
            throw new IllegalArgumentException("expected PAIR.PRODUCT.yyyymmdd but got '" + s + "'");
        }
        return of(CcyPair.parse(parts[0]), ProductType.fromShortName(parts[1]), Integer.parseInt(parts[2]));
    }
}
