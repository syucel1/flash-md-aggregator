package com.turing.md.schema.normalised;

import com.turing.md.schema.Header;
import com.turing.md.schema.MdMessage;
import com.turing.md.schema.io.BinaryIn;
import com.turing.md.schema.io.BinaryOut;

/**
 * Base for md.normalised events: version byte + {@link Header} + body.
 * Subclasses only implement the body.
 */
public abstract class NormalisedEvent implements MdMessage {

    protected final Header header = new Header();

    public final Header header() {
        return header;
    }

    @Override
    public int schemaVersion() {
        return 1;
    }

    @Override
    public final void encode(BinaryOut out) {
        out.writeByte(schemaVersion());
        header.encode(out);
        encodeBody(out);
    }

    @Override
    public final void decode(BinaryIn in) {
        int version = in.readByte();
        if (version < 1) {
            throw new IllegalStateException(getClass().getSimpleName() + ": bad schema version " + version);
        }
        header.decode(in);
        decodeBody(in, version);
        // fields appended by a newer writer: ignore them
        long left = in.remaining();
        if (left > 0) {
            in.skip(left);
        }
    }

    @Override
    public final void reset() {
        header.reset();
        resetBody();
    }

    protected abstract void encodeBody(BinaryOut out);

    protected abstract void decodeBody(BinaryIn in, int version);

    protected abstract void resetBody();

    @Override
    public String toString() {
        return getClass().getSimpleName() + "[" + header + ", " + bodyToString() + "]";
    }

    protected String bodyToString() {
        return "";
    }
}
