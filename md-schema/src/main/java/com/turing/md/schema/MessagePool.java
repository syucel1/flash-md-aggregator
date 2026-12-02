package com.turing.md.schema;

import com.turing.md.schema.aggregated.AggBookSnapshot;
import com.turing.md.schema.aggregated.AggBookUpdate;
import com.turing.md.schema.aggregated.AggViews;
import com.turing.md.schema.control.TradeDateRoll;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.BookSnapshot;
import com.turing.md.schema.normalised.Heartbeat;
import com.turing.md.schema.normalised.InstrumentStatus;
import com.turing.md.schema.normalised.QuoteCancel;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.schema.normalised.SourceStatus;
import com.turing.md.schema.normalised.TradePrint;
import com.turing.md.schema.raw.RawMdEvent;
import com.turing.md.schema.raw.RawSessionEvent;

/**
 * One reusable instance per message type, for decoding. Each subscriber owns its own pool, so
 * decoding is allocation free and single threaded. The returned instance is only valid until the
 * next decode of the same type.
 */
public final class MessagePool {

    private final MdMessage[] byType = new MdMessage[MessageTypes.MAX_TYPE_ID + 1];

    public MessagePool() {
        put(new RawMdEvent());
        put(new RawSessionEvent());
        put(new BookSnapshot());
        put(new BookDelta());
        put(new QuoteLadder());
        put(new QuoteCancel());
        put(new SourceStatus());
        put(new InstrumentStatus());
        put(new TradePrint());
        put(new Heartbeat());
        put(new AggBookUpdate());
        put(new AggBookSnapshot());
        put(new AggViews());
        put(new TradeDateRoll());
    }

    private void put(MdMessage m) {
        if (byType[m.typeId()] != null) {
            throw new IllegalStateException("duplicate type id " + m.typeId());
        }
        byType[m.typeId()] = m;
    }

    public boolean isKnown(int typeId) {
        return typeId >= 0 && typeId < byType.length && byType[typeId] != null;
    }

    public MdMessage instance(int typeId) {
        MdMessage m = isKnown(typeId) ? byType[typeId] : null;
        if (m == null) {
            throw new IllegalArgumentException("unknown message type " + typeId);
        }
        return m;
    }

    /** Decodes a body of type {@code typeId} from {@code in} into the pooled instance and returns it. */
    public MdMessage decode(int typeId, BinaryIn in) {
        MdMessage m = instance(typeId);
        m.decode(in);
        return m;
    }

    /** Fresh instance of a type (for code that needs to keep a copy, e.g. tests and tooling). */
    public static MdMessage newInstance(int typeId) {
        return new MessagePool().instance(typeId);
    }
}
