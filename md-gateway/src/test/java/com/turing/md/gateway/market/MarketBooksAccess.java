package com.turing.md.gateway.market;

import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggViews;

/** {@link MarketBooks} for tests outside this package. */
public final class MarketBooksAccess {

    private MarketBooksAccess() {
    }

    public static AggBook book(long instrument, long bid, long ask, long ts) {
        return MarketBooks.book(instrument, bid, ask, ts);
    }

    public static AggViews views(long instrument, long viewSeq) {
        return MarketBooks.views(instrument, viewSeq);
    }
}
