package com.turing.md.adapter.fix;

import com.turing.md.adapter.RawEventWriter;
import com.turing.md.adapter.fix.view.FixFieldMissing;
import com.turing.md.adapter.fix.view.QfjFixView;
import quickfix.FieldNotFound;
import quickfix.Message;

/**
 * QuickFIX/J front of {@link BookDecoder}: wraps the message in a {@link QfjFixView} and maps
 * missing-field errors back to QuickFIX/J's {@link FieldNotFound} so the session rejects properly.
 * All the decoding logic (and its tests) lives in BookDecoder.
 */
public final class FixBookDecoder {

    public static final char ENTRY_BID = BookDecoder.ENTRY_BID;
    public static final char ENTRY_OFFER = BookDecoder.ENTRY_OFFER;
    public static final char ENTRY_TRADE = BookDecoder.ENTRY_TRADE;

    private final BookDecoder decoder;

    public FixBookDecoder(RawEventWriter writer, BookDecoder.SnapshotRequester snapshotRequester) {
        this(writer, snapshotRequester, BookDecoder.Options.book());
    }

    public FixBookDecoder(RawEventWriter writer, BookDecoder.SnapshotRequester snapshotRequester, BookDecoder.Options options) {
        this.decoder = new BookDecoder(writer, snapshotRequester, options);
    }

    /** @return false if the message type isn't market data this decoder handles */
    public boolean onMessage(Message msg, long tsRecv) throws FieldNotFound {
        try {
            return decoder.onMessage(QfjFixView.of(msg), tsRecv);
        } catch (FixFieldMissing e) {
            throw new FieldNotFound(e.tag());
        }
    }

    public BookDecoder decoder() {
        return decoder;
    }

    public void onSessionLost() {
        decoder.onSessionLost();
    }

    public long snapshots() {
        return decoder.stats().snapshots() + decoder.stats().ladders();
    }

    public long gaps() {
        return decoder.gaps();
    }
}
