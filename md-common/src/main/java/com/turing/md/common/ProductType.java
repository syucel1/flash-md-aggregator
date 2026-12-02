package com.turing.md.common;

/** Product of an instrument. Swaps and NDFs have reserved codes so the wire format won't change when they arrive. */
public enum ProductType {
    SPOT(1, "SP"),
    OUTRIGHT(2, "FW"),
    SWAP(3, "SW"),
    NDF(4, "NDF");

    private static final ProductType[] BY_CODE = new ProductType[16];

    static {
        for (ProductType p : values()) {
            BY_CODE[p.code] = p;
        }
    }

    private final int code;
    private final String shortName;

    ProductType(int code, String shortName) {
        this.code = code;
        this.shortName = shortName;
    }

    public int code() {
        return code;
    }

    public String shortName() {
        return shortName;
    }

    public static ProductType fromCode(int code) {
        ProductType p = code >= 0 && code < BY_CODE.length ? BY_CODE[code] : null;
        if (p == null) {
            throw new IllegalArgumentException("unknown product code " + code);
        }
        return p;
    }

    public static ProductType fromShortName(String s) {
        for (ProductType p : values()) {
            if (p.shortName.equals(s)) {
                return p;
            }
        }
        throw new IllegalArgumentException("unknown product " + s);
    }
}
