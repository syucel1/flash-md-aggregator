package com.turing.md.gateway.ws;

import com.turing.md.gateway.http.HttpException;
import com.turing.md.gateway.http.HttpRequest;
import com.turing.md.gateway.http.HttpResponse;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Set;

/** Server side of the RFC 6455 opening handshake, plus an Origin allow-list (CSWSH protection). */
public final class Handshake {

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";

    private Handshake() {
    }

    public static String acceptKey(String clientKey) {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            byte[] d = sha1.digest((clientKey + GUID).getBytes(StandardCharsets.US_ASCII));
            return Base64.getEncoder().encodeToString(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 missing from the JDK", e);
        }
    }

    /**
     * Validates the upgrade request and builds the 101 response.
     *
     * @param allowedOrigins exact origins allowed ("https://md.example.com"); empty = any (dev only)
     * @throws HttpException 400 / 403 / 426 when the request can't be upgraded
     */
    public static HttpResponse accept(HttpRequest req, Set<String> allowedOrigins) {
        if (!req.isWebSocketUpgrade()) {
            throw new HttpException(400, "not a websocket upgrade");
        }
        if (!"13".equals(req.header("sec-websocket-version"))) {
            throw new HttpException(426, "only websocket version 13");
        }
        String key = req.header("sec-websocket-key");
        if (key == null || !validKey(key)) {
            throw new HttpException(400, "bad Sec-WebSocket-Key");
        }
        if (!allowedOrigins.isEmpty()) {
            String origin = req.header("origin");
            if (origin != null && !allowedOrigins.contains(origin)) {
                throw new HttpException(403, "origin not allowed");
            }
        }
        return new HttpResponse(101)
                .header("Upgrade", "websocket")
                .header("Connection", "Upgrade")
                .header("Sec-WebSocket-Accept", acceptKey(key));
    }

    private static boolean validKey(String key) {
        try {
            return Base64.getDecoder().decode(key).length == 16;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
