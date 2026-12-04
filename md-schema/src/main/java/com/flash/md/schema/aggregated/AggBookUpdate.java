package com.flash.md.schema.aggregated;

import com.flash.md.schema.MessageTypes;

/** Changed levels only (full content of each changed level). rawQty == 0 = level removed. */
public final class AggBookUpdate extends AggBook {

    @Override
    public int typeId() {
        return MessageTypes.AGG_BOOK_UPDATE;
    }
}
