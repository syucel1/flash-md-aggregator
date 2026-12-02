package com.turing.md.schema.aggregated;

import com.turing.md.schema.MessageTypes;

/** Full aggregated book (up to the published depth). Late joiners start from one of these. */
public final class AggBookSnapshot extends AggBook {

    @Override
    public int typeId() {
        return MessageTypes.AGG_BOOK_SNAPSHOT;
    }
}
