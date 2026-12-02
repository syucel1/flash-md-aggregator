package com.turing.md.gateway.http;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HttpRequestTest {

    @Test
    void incrementalParseLeavesTheRestInTheBuffer() {
        HttpRequest r = new HttpRequest();
        byte[] all = "GET /app/main%20x.js?a=1&b=two%2Bthree&a=9 HTTP/1.1\r\nHost: h\r\nX-A: 1\r\nx-a: 2\r\n\r\nEXTRA"
                .getBytes(StandardCharsets.ISO_8859_1);
        assertFalse(r.feed(ByteBuffer.wrap(all, 0, 20)));
        ByteBuffer rest = ByteBuffer.wrap(all, 20, all.length - 20);
        assertTrue(r.feed(rest));
        assertEquals(5, rest.remaining());
        assertEquals("GET", r.method());
        assertEquals("/app/main x.js", r.path());
        assertEquals("1", r.queryParam("a"));
        assertEquals("two+three", r.queryParam("b"));
        assertEquals("1, 2", r.header("X-A"));
    }

    @Test
    void tokensInHeaders() {
        HttpRequest r = HttpRequest.parse("GET / HTTP/1.1\r\nHost: h\r\nConnection: keep-alive, Upgrade\r\nUpgrade: WebSocket\r\n\r\n");
        assertTrue(r.headerHasToken("connection", "upgrade"));
        assertTrue(r.isWebSocketUpgrade());
        assertFalse(r.headerHasToken("connection", "close"));
    }

    @Test
    void badRequests() {
        assertEquals(400, status("GARBAGE\r\n\r\n"));
        assertEquals(400, status("GET http://x/ HTTP/1.1\r\nHost: x\r\n\r\n"));
        assertEquals(400, status("GET / HTTP/1.1\r\nno colon here\r\n\r\n"));
        assertEquals(400, status("GET / HTTP/1.1\r\n\r\n"));
        assertEquals(400, status("GET /%zz HTTP/1.1\r\nHost: h\r\n\r\n"));
        HttpRequest big = new HttpRequest();
        String huge = "GET / HTTP/1.1\r\nX: " + "a".repeat(HttpRequest.MAX_HEADER_BYTES) + "\r\n\r\n";
        assertEquals(431, assertThrows(HttpException.class,
                () -> big.feed(ByteBuffer.wrap(huge.getBytes(StandardCharsets.ISO_8859_1)))).status());
    }

    @Test
    void http10WithoutHostIsFine() {
        assertEquals("/", HttpRequest.parse("GET / HTTP/1.0\r\n\r\n").path());
    }

    private static int status(String req) {
        return assertThrows(HttpException.class, () -> HttpRequest.parse(req)).status();
    }
}
