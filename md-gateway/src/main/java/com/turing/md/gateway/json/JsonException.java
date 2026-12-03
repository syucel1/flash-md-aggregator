package com.turing.md.gateway.json;

/** Malformed JSON, or JSON of the wrong shape. Message is safe to send back to the client. */
public final class JsonException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public JsonException(String message) {
        super(message);
    }
}
