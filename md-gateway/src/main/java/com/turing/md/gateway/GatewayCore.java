package com.turing.md.gateway;

import com.turing.md.common.CcyPair;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.ProductType;
import com.turing.md.gateway.auth.AuthException;
import com.turing.md.gateway.auth.Entitlements;
import com.turing.md.gateway.auth.Jwt;
import com.turing.md.gateway.http.HttpRequest;
import com.turing.md.gateway.http.HttpResponse;
import com.turing.md.gateway.http.StaticFiles;
import com.turing.md.gateway.json.JsonException;
import com.turing.md.gateway.json.JsonReader;
import com.turing.md.gateway.json.JsonWriter;
import com.turing.md.gateway.session.BookRenderer;
import com.turing.md.gateway.session.ClientSession;
import com.turing.md.gateway.session.ClientSubscription;
import com.turing.md.gateway.session.SourceNames;
import com.turing.md.gateway.ws.NioServer;
import com.turing.md.gateway.ws.WsFrames;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.schema.aggregated.FilterProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.LongSupplier;

/**
 * Everything the gateway does, minus sockets and queues: the client protocol, auth, entitlements,
 * subscriptions, conflation and back-pressure, over an {@link AggBookMirror} fed from md.aggregated.
 * Single threaded by design (see {@link Gateway}).
 *
 * <p>Client -&gt; server (JSON text frames):
 * <pre>
 *   {"op":"auth","token":"..."}                    (or ?token= on the WebSocket URL)
 *   {"op":"subscribe","pair":"EURUSD","depth":10,"profile":"EFFECTIVE","composition":true,"throttleMs":100}
 *   {"op":"unsubscribe","pair":"EURUSD"}
 *   {"op":"pairs"}
 *   {"op":"ping","id":7}
 * </pre>
 * Server -&gt; client: hello, authenticated, subscribed, unsubscribed, pairs, book, pong, status, error.
 */
public final class GatewayCore implements NioServer.Handler {

    private static final Logger LOG = LoggerFactory.getLogger(GatewayCore.class);
    private static final int PROTOCOL_VERSION = 1;
    private static final long STATUS_EVERY_NANOS = 5_000_000_000L;

    private final GatewayConfig config;
    private final Jwt jwt;
    private final LongSupplier epochSeconds;
    private final StaticFiles files;
    private final BookRenderer renderer;
    private final AggBookMirror mirror = new AggBookMirror();
    /** ccyPair -&gt; current spot instrument (latest value date seen) */
    private final Map<Integer, Long> spotByPair = new HashMap<>();
    private final List<NioServer.Connection> conns = new ArrayList<>();
    private final JsonWriter w = new JsonWriter();
    private long lastStatusNanos;
    private long booksSent;
    private long deferred;
    private long authFailures;
    private long messagesApplied;

    public GatewayCore(GatewayConfig config, SourceNames names, LongSupplier epochSeconds) {
        this.config = config;
        this.jwt = config.authRequired() ? new Jwt(config.jwtSecret(), 30) : null;
        this.epochSeconds = epochSeconds;
        this.files = config.staticDir() != null ? StaticFiles.directory(config.staticDir()) : StaticFiles.classpath("ui");
        this.renderer = new BookRenderer(names);
    }

    // ------------------------------------------------------------------ market data in

    /** One message from md.aggregated.sN. */
    public void onAggregated(AggBook msg) {
        AggBookMirror.Book b = mirror.apply(msg);
        if (b == null) {
            return;
        }
        messagesApplied++;
        long key = b.instrument();
        if (InstrumentKey.product(key) == ProductType.SPOT) {
            int pair = InstrumentKey.ccyPair(key);
            Long cur = spotByPair.get(pair);
            if (cur == null || InstrumentKey.valueDate(key) >= InstrumentKey.valueDate(cur)) {
                spotByPair.put(pair, key);
            }
        }
    }

    public AggBookMirror mirror() {
        return mirror;
    }

    // ------------------------------------------------------------------ periodic work

    /** Sends whatever is due, applies heartbeats / timeouts. Call often (every few ms). */
    public void tick(long now) {
        for (int i = conns.size() - 1; i >= 0; i--) {
            NioServer.Connection c = conns.get(i);
            ClientSession s = c.attachment();
            if (!s.isAuthenticated()) {
                if (now - s.openedNanos() > config.authTimeoutNanos()) {
                    c.close(WsFrames.CLOSE_POLICY, "authentication timeout");
                }
                continue;
            }
            if (now - c.lastReceivedNanos() > config.idleNanos()) {
                c.close(WsFrames.CLOSE_GOING_AWAY, "idle");
                continue;
            }
            if (now - c.lastReceivedNanos() > config.heartbeatNanos()) {
                c.ping(new byte[0]); // browsers pong automatically, which bumps lastReceived
            }
            sendDue(c, s, now);
        }
        if (now - lastStatusNanos >= STATUS_EVERY_NANOS) {
            lastStatusNanos = now;
            broadcastStatus();
        }
    }

    private void sendDue(NioServer.Connection c, ClientSession s, long now) {
        for (ClientSubscription sub : s.subscriptions()) {
            Long key = spotByPair.get(sub.ccyPair());
            if (key == null) {
                continue;
            }
            AggBookMirror.Book b = mirror.book(key);
            if (b == null || !sub.isDue(key, b.version(), now)) {
                continue;
            }
            if (c.queuedBytes() > config.softQueueBytes()) {
                // slow client: skip this round, the next one sends the then-current book (conflation)
                sub.markDeferred();
                deferred++;
                continue;
            }
            c.send(renderer.render(b, sub, config.scaleFor(sub.ccyPair())));
            sub.markSent(key, b.version(), now);
            booksSent++;
        }
    }

    private void broadcastStatus() {
        if (conns.isEmpty()) {
            return;
        }
        String status = w.reset().beginObject().field("type", "status").field("books", spotByPair.size())
                .field("gaps", mirror.gaps()).field("clients", conns.size()).field("ts", epochSeconds.getAsLong())
                .endObject().toString();
        for (NioServer.Connection c : conns) {
            ClientSession s = c.attachment();
            if (s.isAuthenticated()) {
                c.send(status);
            }
        }
    }

    // ------------------------------------------------------------------ NioServer.Handler

    @Override
    public HttpResponse onHttp(HttpRequest request) {
        if ("/health".equals(request.path())) {
            return HttpResponse.json(200, w.reset().beginObject().field("status", "UP").field("clients", conns.size())
                    .field("books", spotByPair.size()).field("applied", messagesApplied).field("sent", booksSent)
                    .endObject().toString());
        }
        if ("/ws".equals(request.path())) {
            return HttpResponse.error(426, "websocket only").header("Upgrade", "websocket");
        }
        return files.serve(request);
    }

    @Override
    public void onOpen(NioServer.Connection c, HttpRequest request) {
        ClientSession s = new ClientSession(c.id(), c.lastReceivedNanos());
        c.attach(s);
        conns.add(c);
        c.send(w.reset().beginObject().field("type", "hello").field("server", "turing-md-gateway")
                .field("protocol", PROTOCOL_VERSION).field("auth", config.authRequired() ? "required" : "none")
                .endObject().toString());
        if (!config.authRequired()) {
            authenticate(c, s, Entitlements.unrestricted("anonymous", config.maxDepth()));
            return;
        }
        String token = request.queryParam("token");
        if (token != null) {
            tryAuth(c, s, token);
        }
    }

    @Override
    public void onText(NioServer.Connection c, String text) {
        ClientSession s = c.attachment();
        s.countIn();
        Map<String, Object> m;
        String op;
        try {
            m = JsonReader.parseObject(text);
            op = JsonReader.str(m, "op", null);
        } catch (JsonException e) {
            error(c, s, "BAD_REQUEST", e.getMessage(), null);
            return;
        }
        if (op == null) {
            error(c, s, "BAD_REQUEST", "missing op", null);
            return;
        }
        try {
            switch (op) {
                case "auth":
                    tryAuth(c, s, JsonReader.str(m, "token", null));
                    return;
                case "ping":
                    c.send(w.reset().beginObject().field("type", "pong").field("id", JsonReader.num(m, "id", 0))
                            .field("ts", epochSeconds.getAsLong()).endObject().toString());
                    return;
                default:
                    break;
            }
            if (!s.isAuthenticated()) {
                error(c, s, "NOT_AUTHENTICATED", "authenticate first", op);
                return;
            }
            switch (op) {
                case "subscribe":
                    subscribe(c, s, m);
                    break;
                case "unsubscribe":
                    unsubscribe(c, s, m);
                    break;
                case "pairs":
                    pairs(c, s);
                    break;
                default:
                    error(c, s, "UNKNOWN_OP", "unknown op '" + op + "'", op);
            }
        } catch (JsonException | IllegalArgumentException e) {
            error(c, s, "BAD_REQUEST", e.getMessage(), op);
        }
    }

    @Override
    public void onClose(NioServer.Connection c, int code, String reason) {
        conns.remove(c);
        ClientSession s = c.attachment();
        if (s != null && s.isAuthenticated()) {
            LOG.info("client {} ({}) gone: {} {}", c.id(), s.entitlements().user(), code, reason);
        }
    }

    // ------------------------------------------------------------------ ops

    private void tryAuth(NioServer.Connection c, ClientSession s, String token) {
        if (!config.authRequired()) {
            return; // already in
        }
        if (s.isAuthenticated()) {
            error(c, s, "BAD_REQUEST", "already authenticated", "auth");
            return;
        }
        try {
            Entitlements e = Entitlements.fromClaims(jwt.verify(token, epochSeconds.getAsLong()), config.maxDepth());
            authenticate(c, s, e);
        } catch (AuthException e) {
            authFailures++;
            LOG.warn("client {} {}: auth failed: {}", c.id(), c.remote(), e.getMessage());
            error(c, s, "AUTH_FAILED", e.getMessage(), "auth");
            c.close(WsFrames.CLOSE_POLICY, "authentication failed");
        }
    }

    private void authenticate(NioServer.Connection c, ClientSession s, Entitlements e) {
        s.authenticated(e);
        LOG.info("client {} {} authenticated as {}", c.id(), c.remote(), e);
        w.reset().beginObject().field("type", "authenticated").field("user", e.user())
                .field("composition", e.mayseeComposition()).field("maxDepth", e.maxDepth());
        w.name("profiles").beginArray();
        for (FilterProfile p : FilterProfile.values()) {
            if (e.mayUse(p)) {
                w.value(p.name());
            }
        }
        c.send(w.endArray().endObject().toString());
    }

    private void subscribe(NioServer.Connection c, ClientSession s, Map<String, Object> m) {
        Entitlements e = s.entitlements();
        int pair = parsePair(m);
        if (!e.mayView(pair)) {
            error(c, s, "NOT_ENTITLED", "not entitled to " + CcyPair.toString(pair), "subscribe");
            return;
        }
        FilterProfile profile = e.defaultProfile();
        String p = JsonReader.str(m, "profile", null);
        if (p != null) {
            try {
                profile = FilterProfile.valueOf(p.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                error(c, s, "BAD_REQUEST", "unknown profile " + p, "subscribe");
                return;
            }
        }
        if (profile == null || !e.mayUse(profile)) {
            error(c, s, "NOT_ENTITLED", "profile " + p + " not allowed", "subscribe");
            return;
        }
        int depth = (int) Math.max(1, Math.min(e.maxDepth(), JsonReader.num(m, "depth", Math.min(10, e.maxDepth()))));
        boolean comp = JsonReader.bool(m, "composition", false) && e.mayseeComposition();
        long throttle = JsonReader.num(m, "throttleMs", config.conflateNanos() / 1_000_000) * 1_000_000;
        throttle = Math.max(throttle, config.minConflateNanos());
        ClientSubscription sub = new ClientSubscription(pair, profile, depth, comp, throttle);
        if (!s.subscribe(sub)) {
            error(c, s, "LIMIT", "too many subscriptions (max " + ClientSession.MAX_SUBSCRIPTIONS + ")", "subscribe");
            return;
        }
        c.send(w.reset().beginObject().field("type", "subscribed").field("pair", sub.pairName())
                .field("profile", profile.name()).field("depth", depth).field("composition", comp)
                .field("throttleMs", throttle / 1_000_000).field("available", spotByPair.containsKey(pair))
                .endObject().toString());
    }

    private void unsubscribe(NioServer.Connection c, ClientSession s, Map<String, Object> m) {
        int pair = parsePair(m);
        boolean was = s.unsubscribe(pair);
        c.send(w.reset().beginObject().field("type", "unsubscribed").field("pair", CcyPair.toString(pair))
                .field("was", was).endObject().toString());
    }

    private void pairs(NioServer.Connection c, ClientSession s) {
        TreeSet<String> names = new TreeSet<>();
        for (Integer pair : spotByPair.keySet()) {
            if (s.entitlements().mayView(pair)) {
                names.add(CcyPair.toString(pair));
            }
        }
        w.reset().beginObject().field("type", "pairs").name("pairs").beginArray();
        for (String n : names) {
            w.value(n);
        }
        c.send(w.endArray().endObject().toString());
    }

    private static int parsePair(Map<String, Object> m) {
        String p = JsonReader.str(m, "pair", null);
        if (p == null) {
            throw new JsonException("missing pair");
        }
        try {
            return CcyPair.parse(p);
        } catch (IllegalArgumentException e) {
            throw new JsonException("unknown pair " + p);
        }
    }

    private void error(NioServer.Connection c, ClientSession s, String code, String message, String ref) {
        s.countError();
        w.reset().beginObject().field("type", "error").field("code", code).field("message", message);
        if (ref != null) {
            w.field("ref", ref);
        }
        c.send(w.endObject().toString());
    }

    // ------------------------------------------------------------------ stats

    public int clients() {
        return conns.size();
    }

    public long booksSent() {
        return booksSent;
    }

    public long deferred() {
        return deferred;
    }

    public long authFailures() {
        return authFailures;
    }

    public long messagesApplied() {
        return messagesApplied;
    }

    public String statsLine() {
        return "clients=" + conns.size() + " books=" + spotByPair.size() + " applied=" + messagesApplied + " sent=" + booksSent
                + " deferred=" + deferred + " authFailures=" + authFailures + " mirrorGaps=" + mirror.gaps();
    }
}
