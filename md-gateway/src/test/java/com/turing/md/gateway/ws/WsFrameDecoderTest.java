package com.turing.md.gateway.ws;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WsFrameDecoderTest {

    private final List<String> events = new ArrayList<>();
    private final WsFrameDecoder dec = new WsFrameDecoder(1 << 16, new WsFrameDecoder.Listener() {
        @Override
        public void onText(String text) {
            events.add("text:" + text);
        }

        @Override
        public void onBinary(byte[] data) {
            events.add("bin:" + data.length);
        }

        @Override
        public void onPing(byte[] payload) {
            events.add("ping:" + new String(payload, StandardCharsets.UTF_8));
        }

        @Override
        public void onPong(byte[] payload) {
            events.add("pong");
        }

        @Override
        public void onClose(int code, String reason) {
            events.add("close:" + code + ":" + reason);
        }
    });

    /** A client (masked) frame. */
    static byte[] clientFrame(boolean fin, int opcode, byte[] payload) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write((fin ? 0x80 : 0) | opcode);
        int len = payload.length;
        if (len < 126) {
            o.write(0x80 | len);
        } else if (len <= 0xFFFF) {
            o.write(0x80 | 126);
            o.write(len >> 8);
            o.write(len);
        } else {
            o.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) {
                o.write((int) ((long) len >> (8 * i)));
            }
        }
        byte[] mask = {0x12, 0x34, 0x56, 0x78};
        o.write(mask, 0, 4);
        for (int i = 0; i < len; i++) {
            o.write(payload[i] ^ mask[i & 3]);
        }
        return o.toByteArray();
    }

    static byte[] text(String s) {
        return clientFrame(true, WsFrames.OP_TEXT, s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void singleTextFrame() {
        dec.feed(ByteBuffer.wrap(text("{\"op\":\"ping\"}")));
        assertEquals(List.of("text:{\"op\":\"ping\"}"), events);
    }

    @Test
    void frameSplitAcrossReadsByteByByte() {
        byte[] f = text("h\u00e9llo w\u00f6rld");
        for (byte b : f) {
            dec.feed(ByteBuffer.wrap(new byte[] {b}));
        }
        assertEquals(List.of("text:h\u00e9llo w\u00f6rld"), events);
    }

    @Test
    void severalFramesInOneRead() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(text("a"));
        o.writeBytes(clientFrame(true, WsFrames.OP_PING, "hb".getBytes(StandardCharsets.UTF_8)));
        o.writeBytes(text(""));
        dec.feed(ByteBuffer.wrap(o.toByteArray()));
        assertEquals(List.of("text:a", "ping:hb", "text:"), events);
    }

    @Test
    void extendedLengths() {
        String mid = "x".repeat(300);
        String big = "y".repeat(70_000);
        WsFrameDecoder large = new WsFrameDecoder(1 << 20, new WsFrameDecoderTest().listenerInto(events));
        large.feed(ByteBuffer.wrap(text(mid)));
        large.feed(ByteBuffer.wrap(text(big)));
        assertEquals(2, events.size());
        assertEquals(300 + 5, events.get(0).length());
        assertEquals(70_000 + 5, events.get(1).length());
    }

    @Test
    void fragmentedMessageWithControlFrameInTheMiddle() {
        dec.feed(ByteBuffer.wrap(clientFrame(false, WsFrames.OP_TEXT, "hel".getBytes(StandardCharsets.UTF_8))));
        dec.feed(ByteBuffer.wrap(clientFrame(true, WsFrames.OP_PING, new byte[0])));
        dec.feed(ByteBuffer.wrap(clientFrame(false, WsFrames.OP_CONTINUATION, "lo ".getBytes(StandardCharsets.UTF_8))));
        dec.feed(ByteBuffer.wrap(clientFrame(true, WsFrames.OP_CONTINUATION, "there".getBytes(StandardCharsets.UTF_8))));
        assertEquals(List.of("ping:", "text:hello there"), events);
    }

    @Test
    void closeFrames() {
        dec.feed(ByteBuffer.wrap(clientFrame(true, WsFrames.OP_CLOSE, new byte[] {0x03, (byte) 0xE8, 'b', 'y', 'e'})));
        dec.feed(ByteBuffer.wrap(clientFrame(true, WsFrames.OP_CLOSE, new byte[0])));
        assertEquals(List.of("close:1000:bye", "close:1005:"), events);
    }

    @Test
    void protocolViolations() {
        assertCode(WsFrames.CLOSE_PROTOCOL_ERROR, new byte[] {(byte) 0x81, 0x01, 'a'}); // unmasked
        assertCode(WsFrames.CLOSE_PROTOCOL_ERROR, withFirstByte(text("a"), 0xC1)); // RSV1
        assertCode(WsFrames.CLOSE_PROTOCOL_ERROR, clientFrame(true, 0x3, new byte[0])); // reserved opcode
        assertCode(WsFrames.CLOSE_PROTOCOL_ERROR, clientFrame(false, WsFrames.OP_PING, new byte[0]));
        assertCode(WsFrames.CLOSE_PROTOCOL_ERROR, clientFrame(true, WsFrames.OP_PING, new byte[126]));
        assertCode(WsFrames.CLOSE_PROTOCOL_ERROR, clientFrame(true, WsFrames.OP_CONTINUATION, new byte[1]));
        assertCode(WsFrames.CLOSE_PROTOCOL_ERROR, clientFrame(true, WsFrames.OP_CLOSE, new byte[] {0x03}));
        assertCode(WsFrames.CLOSE_PROTOCOL_ERROR, clientFrame(true, WsFrames.OP_CLOSE, new byte[] {0x03, (byte) 0xED}));
        assertCode(WsFrames.CLOSE_BAD_DATA, clientFrame(true, WsFrames.OP_TEXT, new byte[] {(byte) 0xC3, 0x28}));
    }

    @Test
    void newMessageInsideFragmentIsRejected() {
        dec.feed(ByteBuffer.wrap(clientFrame(false, WsFrames.OP_TEXT, new byte[] {'a'})));
        WsProtocolException e = assertThrows(WsProtocolException.class, () -> dec.feed(ByteBuffer.wrap(text("b"))));
        assertEquals(WsFrames.CLOSE_PROTOCOL_ERROR, e.closeCode());
    }

    @Test
    void sizeLimitCountsAllFragments() {
        WsFrameDecoder small = new WsFrameDecoder(10, listenerInto(events));
        small.feed(ByteBuffer.wrap(clientFrame(false, WsFrames.OP_TEXT, new byte[6])));
        WsProtocolException e = assertThrows(WsProtocolException.class,
                () -> small.feed(ByteBuffer.wrap(clientFrame(true, WsFrames.OP_CONTINUATION, new byte[6]))));
        assertEquals(WsFrames.CLOSE_TOO_BIG, e.closeCode());
    }

    @Test
    void serverFramesAreUnmaskedWithTheRightLengthEncoding() {
        ByteBuffer small = WsFrames.text("hi");
        assertEquals(0x81, small.get(0) & 0xFF);
        assertEquals(2, small.get(1));
        ByteBuffer mid = WsFrames.frame(WsFrames.OP_TEXT, new byte[200]);
        assertEquals(126, mid.get(1));
        assertEquals(200, mid.getShort(2));
        ByteBuffer big = WsFrames.frame(WsFrames.OP_BINARY, new byte[70_000]);
        assertEquals(127, big.get(1));
        assertEquals(70_000, big.getLong(2));
        ByteBuffer close = WsFrames.close(1001, "\u00e9".repeat(100));
        assertEquals(2 + 2 + 122, close.remaining(), "reason trimmed to 123 bytes, whole chars");
        byte[] payload = new byte[close.remaining() - 2];
        close.position(2);
        close.get(payload);
        assertArrayEquals(new byte[] {0x03, (byte) 0xE9}, new byte[] {payload[0], payload[1]});
    }

    private void assertCode(int code, byte[] frame) {
        WsFrameDecoder d = new WsFrameDecoder(1 << 16, listenerInto(new ArrayList<>()));
        WsProtocolException e = assertThrows(WsProtocolException.class, () -> d.feed(ByteBuffer.wrap(frame)));
        assertEquals(code, e.closeCode(), e.getMessage());
    }

    private static byte[] withFirstByte(byte[] f, int b0) {
        f[0] = (byte) b0;
        return f;
    }

    WsFrameDecoder.Listener listenerInto(List<String> into) {
        return new WsFrameDecoder.Listener() {
            @Override
            public void onText(String text) {
                into.add("text:" + text);
            }

            @Override
            public void onBinary(byte[] data) {
                into.add("bin");
            }

            @Override
            public void onPing(byte[] payload) {
                into.add("ping");
            }

            @Override
            public void onPong(byte[] payload) {
                into.add("pong");
            }

            @Override
            public void onClose(int code, String reason) {
                into.add("close:" + code);
            }
        };
    }
}
