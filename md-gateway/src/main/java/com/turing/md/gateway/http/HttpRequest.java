package com.turing.md.gateway.http;

import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Just enough HTTP/1.1 request parsing for static files and the WebSocket upgrade: request line
 * and headers, no bodies (we only serve GET / HEAD). Incremental: {@link #feed} until it says done.
 */
public final class HttpRequest {

    public static final int MAX_HEADER_BYTES = 16 * 1024;

    private final StringBuilder raw = new StringBuilder(512);
    private boolean complete;
    private String method;
    private String target;
    private String path;
    private final Map<String, String> query = new LinkedHashMap<>();
    private String version;
    private final Map<String, String> headers = new LinkedHashMap<>();

    /**
     * Consumes bytes up to the end of the header block. Returns true once the request is complete;
     * bytes after the headers stay in {@code in}.
     *
     * @throws HttpException 400 / 431 on garbage or oversize headers
     */
    public boolean feed(ByteBuffer in) {
        while (in.hasRemaining() && !complete) {
            char c = (char) (in.get() & 0xFF); // headers are ISO-8859-1 by spec
            raw.append(c);
            if (raw.length() > MAX_HEADER_BYTES) {
                throw new HttpException(431, "request headers too large");
            }
            int n = raw.length();
            if (n >= 4 && raw.charAt(n - 1) == '\n' && raw.charAt(n - 2) == '\r' && raw.charAt(n - 3) == '\n'
                    && raw.charAt(n - 4) == '\r') {
                parse();
                complete = true;
            }
        }
        return complete;
    }

    /** Whole request in one go (tests, small tools). */
    public static HttpRequest parse(String text) {
        HttpRequest r = new HttpRequest();
        if (!r.feed(ByteBuffer.wrap(text.getBytes(StandardCharsets.ISO_8859_1)))) {
            throw new HttpException(400, "incomplete request");
        }
        return r;
    }

    private void parse() {
        String[] lines = raw.substring(0, raw.length() - 4).split("\r\n", -1);
        String[] rl = lines[0].split(" ");
        if (rl.length != 3 || !rl[2].startsWith("HTTP/1.")) {
            throw new HttpException(400, "bad request line");
        }
        method = rl[0];
        target = rl[1];
        version = rl[2];
        if (!target.startsWith("/")) {
            throw new HttpException(400, "only origin-form targets are supported");
        }
        int q = target.indexOf('?');
        String rawPath = q < 0 ? target : target.substring(0, q);
        try {
            path = URLDecoder.decode(rawPath.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            throw new HttpException(400, "bad path encoding");
        }
        if (q >= 0) {
            for (String kv : target.substring(q + 1).split("&")) {
                if (kv.isEmpty()) {
                    continue;
                }
                int eq = kv.indexOf('=');
                try {
                    String k = URLDecoder.decode(eq < 0 ? kv : kv.substring(0, eq), StandardCharsets.UTF_8);
                    String v = eq < 0 ? "" : URLDecoder.decode(kv.substring(eq + 1), StandardCharsets.UTF_8);
                    query.putIfAbsent(k, v);
                } catch (IllegalArgumentException e) {
                    throw new HttpException(400, "bad query encoding");
                }
            }
        }
        for (int i = 1; i < lines.length; i++) {
            String l = lines[i];
            int colon = l.indexOf(':');
            if (colon <= 0) {
                throw new HttpException(400, "bad header line");
            }
            String name = l.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = l.substring(colon + 1).trim();
            // repeated headers fold into one comma separated value (RFC 7230 §3.2.2)
            headers.merge(name, value, (a, b) -> a + ", " + b);
        }
        if ("HTTP/1.1".equals(version) && !headers.containsKey("host")) {
            throw new HttpException(400, "missing Host");
        }
    }

    public boolean isComplete() {
        return complete;
    }

    public String method() {
        return method;
    }

    /** Decoded path without query. */
    public String path() {
        return path;
    }

    public String target() {
        return target;
    }

    public String version() {
        return version;
    }

    public String header(String name) {
        return headers.get(name.toLowerCase(Locale.ROOT));
    }

    public Map<String, String> headers() {
        return Collections.unmodifiableMap(headers);
    }

    public String queryParam(String name) {
        return query.get(name);
    }

    /** True if a comma separated header contains the token (case insensitive), e.g. Connection: keep-alive, Upgrade. */
    public boolean headerHasToken(String name, String token) {
        String v = header(name);
        if (v == null) {
            return false;
        }
        for (String t : v.split(",")) {
            if (t.trim().equalsIgnoreCase(token)) {
                return true;
            }
        }
        return false;
    }

    public boolean isWebSocketUpgrade() {
        return "GET".equals(method) && headerHasToken("upgrade", "websocket") && headerHasToken("connection", "upgrade");
    }

    @Override
    public String toString() {
        return method + " " + target;
    }
}
