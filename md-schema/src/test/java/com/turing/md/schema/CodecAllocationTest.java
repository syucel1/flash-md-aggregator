package com.turing.md.schema;

import com.turing.md.schema.io.ByteArrayBuffer;
import com.turing.md.schema.normalised.BookDelta;
import com.turing.md.schema.normalised.QuoteLadder;
import com.turing.md.testsupport.AllocationGate;
import org.junit.jupiter.api.Test;

class CodecAllocationTest {

    @Test
    void deltaEncodeDecodeIsAllocationFree() {
        BookDelta out = new BookDelta();
        Fixtures.fill(out);
        BookDelta in = new BookDelta();
        ByteArrayBuffer buf = new ByteArrayBuffer(1024);
        AllocationGate.assertAllocationFree("BookDelta codec", () -> {
            buf.clear();
            out.encode(buf);
            in.decode(buf);
        });
    }

    @Test
    void ladderEncodeDecodeIsAllocationFree() {
        QuoteLadder out = new QuoteLadder();
        Fixtures.fill(out);
        QuoteLadder in = new QuoteLadder();
        MessagePool pool = new MessagePool();
        ByteArrayBuffer buf = new ByteArrayBuffer(1024);
        AllocationGate.assertAllocationFree("QuoteLadder codec", () -> {
            buf.clear();
            out.encode(buf);
            pool.decode(MessageTypes.QUOTE_LADDER, buf);
            in.reset();
        });
    }
}
