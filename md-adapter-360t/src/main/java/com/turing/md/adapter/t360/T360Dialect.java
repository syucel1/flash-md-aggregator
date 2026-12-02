package com.turing.md.adapter.t360;

import com.turing.md.adapter.fix.BookDecoder;
import com.turing.md.adapter.fix.view.FixView;

/**
 * Turns {@link T360Settings} into the decoder plug-ins: where the LP is, which rungs are firm.
 * Kept free of QuickFIX/J so the whole decode path is testable on tag=value text.
 */
public final class T360Dialect {

    static final int QUOTE_CONDITION = 276;
    private static final int NO_PARTY_IDS = 453;
    private static final int PARTY_ID = 448;
    private static final int PARTY_ROLE = 452;

    private final T360Settings settings;
    private final LpDirectory directory;

    public T360Dialect(T360Settings settings, LpDirectory directory) {
        this.settings = settings;
        this.directory = directory;
    }

    public BookDecoder.Options decoderOptions() {
        return BookDecoder.Options.ladders(lpResolver(), settings.quoteValidityNanos()).withEntries(entryFilter());
    }

    /** Raw venue LP id from entry then message, mapped through the directory. */
    public BookDecoder.LpResolver lpResolver() {
        return (msg, entry) -> directory.resolve(venueLpId(msg, entry));
    }

    String venueLpId(FixView msg, FixView entry) {
        if (settings.lpSource() == T360Settings.LpSource.TAG) {
            int tag = settings.lpTag();
            return entry.isSet(tag) ? entry.getString(tag) : msg.getString(tag, null);
        }
        String id = party(entry, settings.lpRole());
        return id != null ? id : party(msg, settings.lpRole());
    }

    private static String party(FixView v, int role) {
        int n = v.groupCount(NO_PARTY_IDS);
        for (int i = 0; i < n; i++) {
            FixView p = v.group(NO_PARTY_IDS, i);
            if (p.getInt(PARTY_ROLE, -1) == role && p.isSet(PARTY_ID)) {
                return p.getString(PARTY_ID);
            }
        }
        return null;
    }

    /** No QuoteCondition = firm; otherwise it must be one of the configured firm values. */
    public BookDecoder.EntryFilter entryFilter() {
        return e -> !e.isSet(QUOTE_CONDITION) || settings.firmConditions().contains(e.getChar(QUOTE_CONDITION));
    }

    public LpDirectory directory() {
        return directory;
    }
}
