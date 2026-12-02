package com.turing.md.gateway.ws;

/** Peer broke RFC 6455; the connection is closed with {@link #closeCode()}. */
public final class WsProtocolException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int closeCode;

    public WsProtocolException(int closeCode, String message) {
        super(message);
        this.closeCode = closeCode;
    }

    public int closeCode() {
        return closeCode;
    }
}
