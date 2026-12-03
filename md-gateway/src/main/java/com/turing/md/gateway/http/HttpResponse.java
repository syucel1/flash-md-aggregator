package com.turing.md.gateway.http;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/** Response with a fully buffered body; our files are small and the UI is a handful of them. */
public final class HttpResponse {

    private final int status;
    private final Map<String, String> headers = new LinkedHashMap<>();
    private byte[] body = new byte[0];
    private boolean headOnly;

    public HttpResponse(int status) {
        this.status = status;
    }

    public static HttpResponse text(int status, String text) {
        return new HttpResponse(status).header("Content-Type", "text/plain; charset=utf-8").body(text.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse json(int status, String json) {
        return new HttpResponse(status).header("Content-Type", "application/json").body(json.getBytes(StandardCharsets.UTF_8));
    }

    public static HttpResponse error(int status, String message) {
        return text(status, status + " " + reason(status) + (message == null || message.isEmpty() ? "" : ": " + message) + "\n");
    }

    public HttpResponse header(String name, String value) {
        headers.put(name, value);
        return this;
    }

    public HttpResponse body(byte[] b) {
        body = b;
        return this;
    }

    /** For HEAD: headers as for GET (Content-Length included) but no body bytes. */
    public HttpResponse headOnly() {
        headOnly = true;
        return this;
    }

    public int status() {
        return status;
    }

    public String header(String name) {
        return headers.get(name);
    }

    public byte[] body() {
        return body;
    }

    public ByteBuffer encode() {
        StringBuilder sb = new StringBuilder(256);
        sb.append("HTTP/1.1 ").append(status).append(' ').append(reason(status)).append("\r\n");
        Map<String, String> h = new LinkedHashMap<>(headers);
        h.putIfAbsent("Date", DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC)));
        h.putIfAbsent("Server", "turing-md-gateway");
        if (status != 101 && status != 304) {
            h.put("Content-Length", Integer.toString(body.length));
        }
        h.putIfAbsent("X-Content-Type-Options", "nosniff");
        for (Map.Entry<String, String> e : h.entrySet()) {
            sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
        }
        sb.append("\r\n");
        byte[] head = sb.toString().getBytes(StandardCharsets.ISO_8859_1);
        int bodyLen = headOnly || status == 101 || status == 304 ? 0 : body.length;
        ByteBuffer out = ByteBuffer.allocate(head.length + bodyLen);
        out.put(head);
        out.put(body, 0, bodyLen);
        out.flip();
        return out;
    }

    public static String reason(int status) {
        switch (status) {
            case 101:
                return "Switching Protocols";
            case 200:
                return "OK";
            case 304:
                return "Not Modified";
            case 400:
                return "Bad Request";
            case 401:
                return "Unauthorized";
            case 403:
                return "Forbidden";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            case 426:
                return "Upgrade Required";
            case 431:
                return "Request Header Fields Too Large";
            case 500:
                return "Internal Server Error";
            case 503:
                return "Service Unavailable";
            default:
                return "Status";
        }
    }
}
