package com.turing.md.gateway.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class StaticFilesTest {

    @TempDir
    Path dir;

    private static HttpRequest get(String path, String extra) {
        return HttpRequest.parse("GET " + path + " HTTP/1.1\r\nHost: h\r\n" + extra + "\r\n");
    }

    @Test
    void normalisation() {
        assertEquals("", StaticFiles.normalise("/"));
        assertEquals("a/c.js", StaticFiles.normalise("/a/./b/../c.js"));
        assertEquals("sub/", StaticFiles.normalise("/sub//"));
        assertNull(StaticFiles.normalise("/../etc/passwd"));
        assertNull(StaticFiles.normalise("/a/../../x"));
        assertNull(StaticFiles.normalise("/.git/config"));
        assertNull(StaticFiles.normalise("/a\\b"));
        assertNull(StaticFiles.normalise("relative"));
    }

    @Test
    void servesFromADirectoryWithEtags() throws IOException {
        Files.writeString(dir.resolve("index.html"), "<h1>md</h1>");
        Files.createDirectories(dir.resolve("js"));
        Files.writeString(dir.resolve("js/app.js"), "console.log(1)");
        StaticFiles f = StaticFiles.directory(dir);

        HttpResponse index = f.serve(get("/", ""));
        assertEquals(200, index.status());
        assertEquals("text/html; charset=utf-8", index.header("Content-Type"));
        assertEquals("no-cache", index.header("Cache-Control"));
        assertEquals("<h1>md</h1>", new String(index.body(), StandardCharsets.UTF_8));

        HttpResponse js = f.serve(get("/js/app.js", ""));
        assertEquals("text/javascript; charset=utf-8", js.header("Content-Type"));
        assertEquals(304, f.serve(get("/js/app.js", "If-None-Match: " + js.header("ETag") + "\r\n")).status());

        assertEquals(404, f.serve(get("/nope.js", "")).status());
        assertEquals(404, f.serve(get("/../" + dir.getFileName() + "/index.html", "")).status());
        assertEquals(405, f.serve(HttpRequest.parse("POST / HTTP/1.1\r\nHost: h\r\n\r\n")).status());
    }

    @Test
    void headHasHeadersButNoBody() throws IOException {
        Files.writeString(dir.resolve("index.html"), "0123456789");
        HttpResponse r = StaticFiles.directory(dir).serve(HttpRequest.parse("HEAD / HTTP/1.1\r\nHost: h\r\n\r\n"));
        String wire = StandardCharsets.ISO_8859_1.decode(r.encode()).toString();
        assertEquals(true, wire.contains("Content-Length: 10"));
        assertEquals(true, wire.endsWith("\r\n\r\n"));
    }

    @Test
    void contentTypes() {
        assertEquals("image/svg+xml", StaticFiles.contentType("a/b.SVG"));
        assertEquals("application/octet-stream", StaticFiles.contentType("README"));
    }
}
