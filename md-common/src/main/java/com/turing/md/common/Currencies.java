package com.turing.md.common;

/**
 * ISO-4217 currency codes as small ints.
 *
 * <p>We use the ISO numeric code (EUR = 978, USD = 840 ...) as the int id. It fits in 10 bits,
 * is stable, and anybody looking at a hex dump of a message can still recognise it. Only the
 * currencies we actually trade are registered; an unknown alpha code is a config error and
 * fails fast rather than being given a made-up id.
 */
public final class Currencies {

    public static final int USD = 840;
    public static final int EUR = 978;
    public static final int GBP = 826;
    public static final int JPY = 392;
    public static final int CHF = 756;
    public static final int AUD = 36;
    public static final int NZD = 554;
    public static final int CAD = 124;
    public static final int SEK = 752;
    public static final int NOK = 578;
    public static final int DKK = 208;
    public static final int HKD = 344;
    public static final int SGD = 702;
    public static final int CNH = 1001; // offshore CNY has no ISO numeric code of its own; 1001 is our convention
    public static final int MXN = 484;
    public static final int ZAR = 710;
    public static final int TRY = 949;
    public static final int PLN = 985;
    public static final int CZK = 203;
    public static final int HUF = 348;
    public static final int ILS = 376;
    public static final int RUB = 643;
    public static final int PHP = 608;
    public static final int INR = 356;
    public static final int KRW = 410;
    public static final int THB = 764;
    public static final int BRL = 986;

    private static final int MAX_ID = 1024;
    private static final String[] ALPHA_BY_ID = new String[MAX_ID + 1];

    static {
        register("USD", USD);
        register("EUR", EUR);
        register("GBP", GBP);
        register("JPY", JPY);
        register("CHF", CHF);
        register("AUD", AUD);
        register("NZD", NZD);
        register("CAD", CAD);
        register("SEK", SEK);
        register("NOK", NOK);
        register("DKK", DKK);
        register("HKD", HKD);
        register("SGD", SGD);
        register("CNH", CNH);
        register("MXN", MXN);
        register("ZAR", ZAR);
        register("TRY", TRY);
        register("PLN", PLN);
        register("CZK", CZK);
        register("HUF", HUF);
        register("ILS", ILS);
        register("RUB", RUB);
        register("PHP", PHP);
        register("INR", INR);
        register("KRW", KRW);
        register("THB", THB);
        register("BRL", BRL);
    }

    private Currencies() {
    }

    private static void register(String alpha, int id) {
        if (id <= 0 || id > MAX_ID) {
            throw new IllegalArgumentException("currency id out of range: " + id);
        }
        if (ALPHA_BY_ID[id] != null) {
            throw new IllegalStateException("duplicate currency id " + id + " for " + alpha + " and " + ALPHA_BY_ID[id]);
        }
        ALPHA_BY_ID[id] = alpha;
    }

    /** Alpha code to id. Accepts any {@link CharSequence} of length 3 starting at {@code offset}. */
    public static int fromAlpha(CharSequence s, int offset) {
        char a = Character.toUpperCase(s.charAt(offset));
        char b = Character.toUpperCase(s.charAt(offset + 1));
        char c = Character.toUpperCase(s.charAt(offset + 2));
        for (int id = 1; id <= MAX_ID; id++) {
            String alpha = ALPHA_BY_ID[id];
            if (alpha != null && alpha.charAt(0) == a && alpha.charAt(1) == b && alpha.charAt(2) == c) {
                return id;
            }
        }
        throw new IllegalArgumentException("unknown currency: " + s.subSequence(offset, offset + 3));
    }

    public static int fromAlpha(CharSequence s) {
        if (s.length() != 3) {
            throw new IllegalArgumentException("currency code must have 3 letters: '" + s + "'");
        }
        return fromAlpha(s, 0);
    }

    public static String toAlpha(int id) {
        String alpha = id > 0 && id <= MAX_ID ? ALPHA_BY_ID[id] : null;
        if (alpha == null) {
            throw new IllegalArgumentException("unknown currency id: " + id);
        }
        return alpha;
    }

    public static boolean isKnown(int id) {
        return id > 0 && id <= MAX_ID && ALPHA_BY_ID[id] != null;
    }
}
