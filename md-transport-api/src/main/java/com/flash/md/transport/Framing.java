package com.flash.md.transport;

import com.flash.md.schema.MdMessage;
import com.flash.md.schema.MessagePool;
import com.flash.md.schema.io.BinaryIn;
import com.flash.md.schema.io.BinaryOut;

/**
 * Frame = one byte type id + message body. Shared by all transports so the bytes in a Chronicle
 * queue file and an in-memory stream are identical (handy when comparing replays).
 */
public final class Framing {

    private Framing() {
    }

    public static void write(MdMessage msg, BinaryOut out) {
        out.writeByte(msg.typeId());
        msg.encode(out);
    }

    /** Reads one frame into the pool's instance; returns null (after skipping the body) for unknown types. */
    public static MdMessage read(BinaryIn in, MessagePool pool) {
        int type = in.readByte() & 0xFF;
        if (!pool.isKnown(type)) {
            long left = in.remaining();
            if (left > 0) {
                in.skip(left);
            }
            return null;
        }
        return pool.decode(type, in);
    }
}
