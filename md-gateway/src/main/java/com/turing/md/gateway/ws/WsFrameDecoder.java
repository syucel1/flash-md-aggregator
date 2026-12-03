package com.turing.md.gateway.ws;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Incremental RFC 6455 decoder for frames sent by a client: feed it whatever arrived on the
 * socket, it calls the listener for each complete message / control frame and keeps any partial
 * frame for the next feed.
 *
 * <p>Enforces what a server must: client frames masked, no reserved bits (no extensions are
 * negotiated), control frames short and unfragmented, continuation ordering, UTF-8 text, and a
 * maximum message size (browsers have no reason to send us anything big).
 */
public final class WsFrameDecoder {

    /** What the decoder found. Called on the I/O thread. */
    public interface Listener {
        void onText(String text);

        void onBinary(byte[] data);

        void onPing(byte[] payload);

        void onPong(byte[] payload);

        /** code 1005 if the peer sent none */
        void onClose(int code, String reason);
    }

    private final int maxMessageBytes;
    private final Listener listener;

    // partial frame header state
    private final byte[] header = new byte[14];
    private int headerHave;
    private int headerNeed = 2;
    private boolean headerDone;
    private boolean fin;
    private int opcode;
    private long payloadLen;
    private final byte[] mask = new byte[4];
    private byte[] payload;
    private int payloadHave;

    // fragmented message being assembled
    private int fragmentOpcode = -1;
    private final ByteArrayOutputStream fragmets = new ByteArrayOutputStream();

    public WsFrameDecoder(int maxMessageBytes, Listener listener) {
        this.maxMessageBytes = maxMessageBytes;
        this.listener = listener;
    }

    /** Consumes all of {@code in}. Throws {@link WsProtocolException} on anything the peer got wrong. */
    public void feed(ByteBuffer in) {
        while (in.hasRemaining()) {
            if (!headerDone) {
                readHeader(in);
                if (!headerDone) {
                    return;
                }
                if (payloadLen == 0) {
                    frameComplete();
                    continue;
                }
            }
            int n = (int) Math.min(in.remaining(), payloadLen - payloadHave);
            in.get(payload, payloadHave, n);
            payloadHave += n;
            if (payloadHave == payloadLen) {
                frameComplete();
            }
        }
    }

    private void readHeader(ByteBuffer in) {
        while (headerHave < headerNeed && in.hasRemaining()) {
            header[headerHave++] = in.get();
            if (headerHave == 2) {
                int b0 = header[0] & 0xFF;
                int b1 = header[1] & 0xFF;
                if ((b0 & 0x70) != 0) {
                    throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "reserved bits set");
                }
                if ((b1 & 0x80) == 0) {
                    throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "client frames must be masked");
                }
                int len7 = b1 & 0x7F;
                headerNeed = 2 + (len7 == 126 ? 2 : len7 == 127 ? 8 : 0) + 4;
            }
        }
        if (headerHave < headerNeed) {
            return;
        }
        int b0 = header[0] & 0xFF;
        fin = (b0 & 0x80) != 0;
        opcode = b0 & 0x0F;
        int len7 = header[1] & 0x7F;
        int p = 2;
        if (len7 == 126) {
            payloadLen = ((header[2] & 0xFF) << 8) | (header[3] & 0xFF);
            p = 4;
        } else if (len7 == 127) {
            payloadLen = 0;
            for (int i = 0; i < 8; i++) {
                payloadLen = (payloadLen << 8) | (header[2 + i] & 0xFF);
            }
            p = 10;
            if (payloadLen < 0) {
                throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "negative length");
            }
        } else {
            payloadLen = len7;
        }
        System.arraycopy(header, p, mask, 0, 4);
        validateFrame();
        payload = new byte[(int) payloadLen];
        payloadHave = 0;
        headerDone = true;
    }

    private void validateFrame() {
        switch (opcode) {
            case WsFrames.OP_CONTINUATION:
            case WsFrames.OP_TEXT:
            case WsFrames.OP_BINARY:
            case WsFrames.OP_CLOSE:
            case WsFrames.OP_PING:
            case WsFrames.OP_PONG:
                break;
            default:
                throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "unknown opcode " + opcode);
        }
        if (WsFrames.isControl(opcode)) {
            if (!fin) {
                throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "fragmented control frame");
            }
            if (payloadLen > WsFrames.MAX_CONTROL_PAYLOAD) {
                throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "control frame too long");
            }
            return;
        }
        if (opcode == WsFrames.OP_CONTINUATION && fragmentOpcode < 0) {
            throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "continuation without a start");
        }
        if (opcode != WsFrames.OP_CONTINUATION && fragmentOpcode >= 0) {
            throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "new message inside a fragmented one");
        }
        long total = payloadLen + (fragmentOpcode >= 0 ? fragmets.size() : 0);
        if (total > maxMessageBytes) {
            throw new WsProtocolException(WsFrames.CLOSE_TOO_BIG, "message larger than " + maxMessageBytes + " bytes");
        }
    }

    private void frameComplete() {
        for (int i = 0; i < payload.length; i++) {
            payload[i] ^= mask[i & 3];
        }
        byte[] data = payload;
        headerDone = false;
        headerHave = 0;
        headerNeed = 2;
        payload = null;

        switch (opcode) {
            case WsFrames.OP_PING:
                listener.onPing(data);
                return;
            case WsFrames.OP_PONG:
                listener.onPong(data);
                return;
            case WsFrames.OP_CLOSE:
                onCloseFrame(data);
                return;
            default:
                break;
        }
        if (opcode != WsFrames.OP_CONTINUATION) {
            if (fin) {
                deliver(opcode, data);
                return;
            }
            fragmentOpcode = opcode;
            fragmets.reset();
        }
        fragmets.write(data, 0, data.length);
        if (fin) {
            int op = fragmentOpcode;
            fragmentOpcode = -1;
            deliver(op, fragmets.toByteArray());
            fragmets.reset();
        }
    }

    private void deliver(int op, byte[] data) {
        if (op == WsFrames.OP_TEXT) {
            listener.onText(utf8(data));
        } else {
            listener.onBinary(data);
        }
    }

    private void onCloseFrame(byte[] data) {
        if (data.length == 0) {
            listener.onClose(WsFrames.CLOSE_NO_STATUS, "");
            return;
        }
        if (data.length == 1) {
            throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "close frame with 1 byte payload");
        }
        int code = ((data[0] & 0xFF) << 8) | (data[1] & 0xFF);
        if (!WsFrames.isValidReceivedCloseCode(code)) {
            throw new WsProtocolException(WsFrames.CLOSE_PROTOCOL_ERROR, "invalid close code " + code);
        }
        byte[] reason = new byte[data.length - 2];
        System.arraycopy(data, 2, reason, 0, reason.length);
        listener.onClose(code, utf8(reason));
    }

    private static String utf8(byte[] b) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            throw new WsProtocolException(WsFrames.CLOSE_BAD_DATA, "invalid UTF-8");
        }
    }
}
