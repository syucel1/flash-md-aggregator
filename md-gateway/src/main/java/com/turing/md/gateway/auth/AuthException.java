package com.turing.md.gateway.auth;

/** Token rejected. The message says why and never contains the token. */
public final class AuthException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public AuthException(String message) {
        super(message);
    }
}
