package com.turing.md.transport;

import com.turing.md.schema.MdMessage;
import com.turing.md.schema.MessagePool;
import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.schema.normalised.Heartbeat;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FramingTest {

    @Test
    void unknownTypeIsSkippedNotFatal() {
        ByteArrayBuffer b = new ByteArrayBuffer();
        b.writeByte(99);          // type id from a future build
        b.writeLong(123);
        assertNull(Framing.read(b, new MessagePool()));
        assertEquals(0, b.remaining());
    }

    @Test
    void knownTypeRoundTrips() {
        Heartbeat hb = new Heartbeat();
        hb.header().tsNorm(42);
        ByteArrayBuffer b = new ByteArrayBuffer();
        Framing.write(hb, b);
        MdMessage m = Framing.read(b, new MessagePool());
        assertTrue(m instanceof Heartbeat);
        assertEquals(42, ((Heartbeat) m).header().tsNorm());
    }

    @Test
    void streamNames() {
        assertEquals("raw.lseg", Streams.raw("LSEG"));
        assertEquals("md.aggregated.s1", Streams.aggregated(1));
        assertThrows(IllegalArgumentException.class, () -> Streams.validate("md/normalised"));
    }
}
