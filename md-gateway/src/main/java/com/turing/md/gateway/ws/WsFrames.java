package com.turing.md.gateway.ws;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/** RFC 6455 constants and server side (unmasked) frame encoding. */
public final class WsFrames {

    public static final int OP_CONTINUATION = 0x0;
    public static final int OP_TEXT = 0x1;
    public static final int OP_BINARY = 0x2;
    public static final int OP_CLOSE = 0x8;
    public static final int OP_PING = 0x9;
    public static final int OP_PONG = 0xA;

    public static final int CLOSE_NORMAL = 1000;
    public static final int CLOSE_GOING_AWAY = 1001;
    public static final int CLOSE_PROTOCOL_ERROR = 1002;
    public static final int CLOSE_UNSUPPORTED = 1003;
    public static final int CLOSE_NO_STATUS = 1005;
    public static final int CLOSE_BAD_DATA = 1007;
    public static final int CLOSE_POLICY = 1008;
    public static final int CLOSE_TOO_BIG = 1009;
    public static final int CLOSE_INTERNAL = 1011;

    /** Control frames carry at most this much payload. */
    public static final int MAX_CONTROL_PAYLOAD = 125;

    private WsFrames() {
    }

    public static boolean isControl(int opcode) {
        return (opcode & 0x8) != 0;
    }

    public static ByteBuffer text(CharSequence s) {
        return frame(OP_TEXT, s.toString().getBytes(StandardCharsets.UTF_8));
    }

    public static ByteBuffer frame(int opcode, byte[] payload) {
        return frame(opcode, payload, 0, payload.length);
    }

    /** One final, unmasked frame (servers never mask). */
    public static ByteBuffer frame(int opcode, byte[] payload, int off, int len) {
        if (isControl(opcode) && len > MAX_CONTROL_PAYLOAD) {
            throw new IllegalArgumentException("control frame payload " + len + " > 125");
        }
        int header = len < 126 ? 2 : len <= 0xFFFF ? 4 : 10;
        ByteBuffer b = ByteBuffer.allocate(header + len);
        b.put((byte) (0x80 | opcode));
        if (len < 126) {
            b.put((byte) len);
        } else if (len <= 0xFFFF) {
            b.put((byte) 126);
            b.putShort((short) len);
        } else {
            b.put((byte) 127);
            b.putLong(len);
        }
        b.put(payload, off, len);
        b.flip();
        return b;
    }

    /** Close frame with code and a reason trimmed to fit (control frame limit, whole UTF-8 chars). */
    public static ByteBuffer close(int code, String reason) {
        byte[] r = reason == null ? new byte[0] : reason.getBytes(StandardCharsets.UTF_8);
        int rlen = Math.min(r.length, MAX_CONTROL_PAYLOAD - 2);
        while (rlen > 0 && rlen < r.length && (r[rlen] & 0xC0) == 0x80) {
            rlen--; // don't cut a multi-byte char in half
        }
        byte[] p = new byte[2 + rlen];
        p[0] = (byte) (code >> 8);
        p[1] = (byte) code;
        System.arraycopy(r, 0, p, 2, rlen);
        return frame(OP_CLOSE, p);
    }

    /** Codes a peer may legitimately send in a close frame (RFC 6455 §7.4). */
    public static boolean isValidReceivedCloseCode(int code) {
        if (code >= 3000 && code <= 4999) {
            return true;
        }
        switch (code) {
            case 1000:
            case 1001:
            case 1002:
            case 1003:
            case 1007:
            case 1008:
            case 1009:
            case 1010:
            case 1011:
                return true;
            default:
                return false;
        }
    }
}
