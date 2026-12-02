package com.turing.md.normaliser;

import com.turing.md.common.collections.Long2ObjectHashMap;

/**
 * (venue, symbol, tenor) -&gt; resolved instrument, valid for one trade date. Lookups hash the
 * char sequences in place, so the hot path doesn't build Strings. Entries are created on the
 * first sight of a symbol (that allocation is fine) and dropped on the trade date roll.
 */
final class InstrumentCache {

    /** Resolution result. Immutable once built. */
    static final class Entry {
        final int venueId;
        final String symbol;
        final String tenor;
        final int ccyPair;
        final long instrument;
        final int priceScale;
        final int valueDate;
        /** our code for the resolved tenor ("1M", "SN", "BROKEN"), "" for spot */
        final String tenorCode;
        final boolean spot;

        Entry(int venueId, String symbol, String tenor, int ccyPair, long instrument, int priceScale, int valueDate,
              String tenorCode) {
            this.venueId = venueId;
            this.symbol = symbol;
            this.tenor = tenor;
            this.ccyPair = ccyPair;
            this.instrument = instrument;
            this.priceScale = priceScale;
            this.valueDate = valueDate;
            this.tenorCode = tenorCode;
            this.spot = tenorCode.isEmpty();
        }

        boolean matches(int venue, CharSequence sym, CharSequence ten) {
            return venueId == venue && contentEquals(symbol, sym) && contentEquals(tenor, ten);
        }
    }

    private final Long2ObjectHashMap<Entry> entries = new Long2ObjectHashMap<>(256);

    static long hash(int venueId, CharSequence symbol, CharSequence tenor) {
        long h = 1125899906842597L ^ venueId;
        for (int i = 0; i < symbol.length(); i++) {
            h = 31 * h + symbol.charAt(i);
        }
        h = 31 * h + '|';
        for (int i = 0; i < tenor.length(); i++) {
            h = 31 * h + tenor.charAt(i);
        }
        return h == Long.MIN_VALUE ? 0 : h;
    }

    /** Null if not cached (or a hash collision with a different key, which then just isn't cached). */
    Entry get(long hash, int venueId, CharSequence symbol, CharSequence tenor) {
        Entry e = entries.get(hash);
        return e != null && e.matches(venueId, symbol, tenor) ? e : null;
    }

    void put(long hash, Entry e) {
        Entry existing = entries.get(hash);
        if (existing == null) {
            entries.put(hash, e);
        }
    }

    void clear() {
        entries.clear();
    }

    int size() {
        return entries.size();
    }

    private static boolean contentEquals(String a, CharSequence b) {
        if (a.length() != b.length()) {
            return false;
        }
        for (int i = 0; i < a.length(); i++) {
            if (a.charAt(i) != b.charAt(i)) {
                return false;
            }
        }
        return true;
    }
}
