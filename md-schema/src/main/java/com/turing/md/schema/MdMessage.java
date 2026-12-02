package com.turing.md.schema;

import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * A message on one of the md.* streams.
 *
 * <p>Instances are <b>mutable and reused</b>: producers fill one instance per message type and
 * publish it over and over; consumers get a flyweight that is only valid inside the callback.
 * Never keep a reference to a received message, copy what you need.
 *
 * <p>Wire layout of every message body starts with a one byte schema version. Fields are only
 * ever appended (design doc 04 §4); readers stop at the fields they know and skip the rest.
 */
public interface MdMessage {

    /** Stable type id, see {@link MessageTypes}. Persisted, never re-use a retired id. */
    int typeId();

    /** Schema version written by this build for this type. */
    int schemaVersion();

    void encode(BinaryOut out);

    void decode(BinaryIn in);

    /** Puts the instance back to its initial state so it can be filled again. */
    void reset();
}
