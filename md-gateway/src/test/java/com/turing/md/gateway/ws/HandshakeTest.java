package com.turing.md.gateway.ws;

import com.turing.md.gateway.http.HttpException;
import com.turing.md.gateway.http.HttpRequest;
import com.turing.md.gateway.http.HttpResponse;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class HandshakeTest {

    private static String upgrade(String extra) {
        return "GET /ws?token=abc HTTP/1.1\r\nHost: localhost:8080\r\nUpgrade: websocket\r\nConnection: keep-alive, Upgrade\r\n"
                + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\nSec-WebSocket-Version: 13\r\n" + extra + "\r\n";
    }

    @Test
    void rfcExampleKey() {
        // RFC 6455 §1.3
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", Handshake.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="));
    }

    @Test
    void acceptsAValidUpgrade() {
        HttpRequest r = HttpRequest.parse(upgrade("Origin: https://md.example.com\r\n"));
        HttpResponse resp = Handshake.accept(r, Set.of("https://md.example.com"));
        assertEquals(101, resp.status());
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", resp.header("Sec-WebSocket-Accept"));
        assertEquals("abc", r.queryParam("token"));
    }

    @Test
    void rejections() {
        assertEquals(403, status(upgrade("Origin: https://evil.example\r\n"), Set.of("https://md.example.com")));
        assertEquals(426, status(upgrade("").replace("Version: 13", "Version: 8"), Set.of()));
        assertEquals(400, status(upgrade("").replace("dGhlIHNhbXBsZSBub25jZQ==", "short"), Set.of()));
        assertEquals(400, status("GET / HTTP/1.1\r\nHost: x\r\n\r\n", Set.of()));
    }

    private static int status(String req, Set<String> origins) {
        return assertThrows(HttpException.class, () -> Handshake.accept(HttpRequest.parse(req), origins)).status();
    }
}
