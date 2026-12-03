package com.turing.md.gateway.http;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Serves the trader UI: from a directory (dev, edit and reload) or from the classpath (the built
 * UI packaged in the jar). Paths are normalised and anything escaping the root is a 404, not a 403,
 * so probing tells nothing. Classpath content is cached with an ETag; directory content is read
 * every time so a rebuilt UI shows up without a restart.
 */
public final class StaticFiles {

    private static final Map<String, String> TYPES = new HashMap<>();

    static {
        TYPES.put("html", "text/html; charset=utf-8");
        TYPES.put("js", "text/javascript; charset=utf-8");
        TYPES.put("mjs", "text/javascript; charset=utf-8");
        TYPES.put("css", "text/css; charset=utf-8");
        TYPES.put("json", "application/json");
        TYPES.put("map", "application/json");
        TYPES.put("svg", "image/svg+xml");
        TYPES.put("png", "image/png");
        TYPES.put("ico", "image/x-icon");
        TYPES.put("woff2", "font/woff2");
        TYPES.put("txt", "text/plain; charset=utf-8");
    }

    private record Cached(byte[] body, String etag) {
    }

    private final Path dir;
    private final String classpathRoot;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private StaticFiles(Path dir, String classpathRoot) {
        this.dir = dir;
        this.classpathRoot = classpathRoot;
    }

    public static StaticFiles directory(Path dir) {
        return new StaticFiles(dir.toAbsolutePath().normalize(), null);
    }

    /** e.g. "ui" for resources under src/main/resources/ui */
    public static StaticFiles classpath(String root) {
        return new StaticFiles(null, root.endsWith("/") ? root : root + "/");
    }

    public HttpResponse serve(HttpRequest req) {
        boolean head = "HEAD".equals(req.method());
        if (!"GET".equals(req.method()) && !head) {
            return HttpResponse.error(405, null).header("Allow", "GET, HEAD");
        }
        String rel = normalise(req.path());
        if (rel == null) {
            return HttpResponse.error(404, null);
        }
        if (rel.isEmpty() || rel.endsWith("/")) {
            rel = rel + "index.html";
        }
        Cached c = load(rel);
        if (c == null) {
            return HttpResponse.error(404, null);
        }
        String inm = req.header("if-none-match");
        if (inm != null && inm.equals(c.etag())) {
            return new HttpResponse(304).header("ETag", c.etag());
        }
        HttpResponse r = new HttpResponse(200)
                .header("Content-Type", contentType(rel))
                .header("ETag", c.etag())
                .header("Cache-Control", rel.endsWith("index.html") ? "no-cache" : "max-age=300")
                .body(c.body());
        return head ? r.headOnly() : r;
    }

    /** "/a/./b/../c.js" -&gt; "a/c.js", "/sub/" -&gt; "sub/"; null if it climbs out of the root or has odd characters. */
    static String normalise(String path) {
        if (path == null || !path.startsWith("/") || path.indexOf('\0') >= 0 || path.indexOf('\\') >= 0) {
            return null;
        }
        Deque<String> stack = new ArrayDeque<>();
        for (String p : path.substring(1).split("/")) {
            if (p.isEmpty() || p.equals(".")) {
                continue;
            }
            if (p.equals("..")) {
                if (stack.isEmpty()) {
                    return null;
                }
                stack.removeLast();
                continue;
            }
            if (p.startsWith(".")) {
                return null; // no dotfiles
            }
            stack.addLast(p);
        }
        String joined = String.join("/", stack);
        return path.endsWith("/") && !joined.isEmpty() ? joined + "/" : joined;
    }

    private Cached load(String rel) {
        if (dir != null) {
            Path p = dir.resolve(rel).normalize();
            if (!p.startsWith(dir) || !Files.isRegularFile(p)) {
                return null;
            }
            try {
                byte[] b = Files.readAllBytes(p);
                return new Cached(b, etag(b));
            } catch (IOException e) {
                return null;
            }
        }
        return cache.computeIfAbsent(rel, r -> {
            try (InputStream in = StaticFiles.class.getClassLoader().getResourceAsStream(classpathRoot + r)) {
                if (in == null) {
                    return null;
                }
                byte[] b = in.readAllBytes();
                return new Cached(b, etag(b));
            } catch (IOException e) {
                return null;
            }
        });
    }

    static String contentType(String rel) {
        int dot = rel.lastIndexOf('.');
        String ext = dot < 0 ? "" : rel.substring(dot + 1).toLowerCase(Locale.ROOT);
        return TYPES.getOrDefault(ext, "application/octet-stream");
    }

    private static String etag(byte[] b) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(b);
            return "\"" + HexFormat.of().formatHex(d, 0, 12) + "\"";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
