package com.turing.md.gateway;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Dates;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.ProductType;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.Tenor;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TenorLadder;
import com.turing.md.gateway.auth.AuthException;
import com.turing.md.gateway.auth.Entitlements;
import com.turing.md.gateway.auth.Jwt;
import com.turing.md.gateway.http.HttpRequest;
import com.turing.md.gateway.http.HttpResponse;
import com.turing.md.gateway.http.StaticFiles;
import com.turing.md.gateway.json.JsonException;
import com.turing.md.gateway.json.JsonReader;
import com.turing.md.gateway.json.JsonWriter;
import com.turing.md.gateway.market.ForwardGridRenderer;
import com.turing.md.gateway.market.InstrumentIndex;
import com.turing.md.gateway.market.ViewsRenderer;
import com.turing.md.gateway.session.BookRenderer;
import com.turing.md.gateway.session.ClientSession;
import com.turing.md.gateway.session.ClientSubscription;
import com.turing.md.gateway.session.GridSubscription;
import com.turing.md.gateway.session.SourceNames;
import com.turing.md.gateway.ws.NioServer;
import com.turing.md.gateway.ws.WsFrames;
import com.turing.md.schema.aggregated.AggBook;
import com.turing.md.schema.aggregated.AggBookMirror;
import com.turing.md.schema.aggregated.AggViews;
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
 *   {"op":"subscribe","pair":"EURUSD","tenor":"1M","depth":10,"profile":"EFFECTIVE","composition":true,
 *    "throttleMs":100,"views":true}                 (tenor defaults to spot, views to false)
 *   {"op":"unsubscribe","pair":"EURUSD","tenor":"1M"}
 *   {"op":"forwards","pair":"EURUSD","profile":"EFFECTIVE"}     forwards grid, see ForwardGridRenderer
 *   {"op":"unforwards","pair":"EURUSD"}
 *   {"op":"pairs"}
 *   {"op":"ping","id":7}
 * </pre>
 * Server -&gt; client: hello, authenticated, subscribed, unsubscribed, pairs, book, views, fwdgrid,
 * forwards, unforwards, pong, status, error.
 */
public final class GatewayCore implements NioServer.Handler {

    private static final Logger LOG = LoggerFactory.getLogger(GatewayCore.class);
    private static final int PROTOCOL_VERSION = 1;
    private static final long STATUS_EVERY_NANOS = 5_000_000_000L;
    /** The grid is a dozen books folded into one message: no point going faster than a person reads. */
    private static final long GRID_MIN_THROTTLE_NANOS = 250_000_000L;

    private final GatewayConfig config;
    private final Jwt jwt;
    private final LongSupplier epochSeconds;
    private final StaticFiles files;
    private final BookRenderer renderer;
    private final ViewsRenderer viewsRenderer;
    private final ForwardGridRenderer gridRenderer = new ForwardGridRenderer();
    private final AggBookMirror mirror = new AggBookMirror();
    private final InstrumentIndex index;
    /** instrument -&gt; latest views the engine published for it (copies, the transport reuses its message) */
    private final Map<Long, AggViews> views = new HashMap<>();
    private final List<NioServer.Connection> conns = new ArrayList<>();
    private final JsonWriter w = new JsonWriter();
    private long lastStatusNanos;
    private long booksSent;
    private long viewsSent;
    private long gridsSent;
    private long deferred;
    private long authFailures;
    private long messagesApplied;

    public GatewayCore(GatewayConfig config, SourceNames names, LongSupplier epochSeconds) {
        this.config = config;
        this.jwt = config.authRequired() ? new Jwt(config.jwtSecret(), 30) : null;
        this.epochSeconds = epochSeconds;
        this.files = config.staticDir() != null ? StaticFiles.directory(config.staticDir()) : StaticFiles.classpath("ui");
        this.renderer = new BookRenderer(names);
        this.viewsRenderer = new ViewsRenderer(names);
        this.index = new InstrumentIndex(HolidayCalendars.bundled(), config.forwardTenors());
    }

    // ------------------------------------------------------------------ market data in

    /** One message from md.aggregated.sN. */
    public void onAggregated(AggBook msg) {
        AggBookMirror.Book b = mirror.apply(msg);
        if (b == null) {
            return;
        }
        messagesApplied++;
        if (index.onBook(b.instrument(), msg.tsAgg())) {
            // new trade date: views of books that are now in the past are just noise
            views.keySet().removeIf(k -> InstrumentKey.product(k) == ProductType.OUTRIGHT
                    && InstrumentKey.valueDate(k) < index.tradeDate());
            LOG.info("trade date rolled to {}, {} books indexed", index.tradeDate(), index.bookCount());
        }
    }

    /** One views message from md.aggregated.sN. */
    public void onViews(AggViews msg) {
        if (mirror.book(msg.instrument()) == null) {
            return; // the book comes first; without it nobody can subscribe to these yet
        }
        AggViews v = views.get(msg.instrument());
        if (v == null) {
            v = new AggViews();
            views.put(msg.instrument(), v);
        }
        v.copyFrom(msg);
    }

    public InstrumentIndex index() {
        return index;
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
            long key = sub.isSpot() ? index.spot(sub.ccyPair()) : index.resolve(sub.ccyPair(), sub.tenor());
            if (key == InstrumentKey.NONE) {
                continue;
            }
            AggBookMirror.Book b = mirror.book(key);
            if (b == null) {
                continue;
            }
            if (sub.isDue(key, b.version(), now)) {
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
            AggViews v = sub.views() ? views.get(key) : null;
            if (v != null && sub.viewsDue(v.viewSeq(), now) && c.queuedBytes() <= config.softQueueBytes()) {
                c.send(viewsRenderer.render(v, sub.pairName(), sub.tenor(), config.scaleFor(sub.ccyPair())));
                sub.markViewsSent(v.viewSeq(), now);
                viewsSent++;
            }
        }
        for (GridSubscription g : s.grids()) {
            long fp = gridRenderer.fingerprint(g.ccyPair(), index, mirror);
            if (!g.isDue(fp, now)) {
                continue;
            }
            if (c.queuedBytes() > config.softQueueBytes()) {
                deferred++;
                continue;
            }
            c.send(gridRenderer.render(g.ccyPair(), g.pairName(), index, mirror, g.profile(), config.scaleFor(g.ccyPair())));
            g.markSent(fp, now);
            gridsSent++;
        }
    }

    private void broadcastStatus() {
        if (conns.isEmpty()) {
            return;
        }
        String status = w.reset().beginObject().field("type", "status").field("books", index.bookCount())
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
                    .field("books", index.bookCount()).field("applied", messagesApplied).field("sent", booksSent)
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
                case "forwards":
                    forwards(c, s, m);
                    break;
                case "unforwards":
                    unforwards(c, s, m);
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
        String tenor = parseTenor(m);
        FilterProfile profile = profile(c, s, m, "subscribe");
        if (profile == null) {
            return;
        }
        int depth = (int) Math.max(1, Math.min(e.maxDepth(), JsonReader.num(m, "depth", Math.min(10, e.maxDepth()))));
        boolean comp = JsonReader.bool(m, "composition", false) && e.mayseeComposition();
        long throttle = JsonReader.num(m, "throttleMs", config.conflateNanos() / 1_000_000) * 1_000_000;
        throttle = Math.max(throttle, config.minConflateNanos());
        boolean wantViews = JsonReader.bool(m, "views", false);
        ClientSubscription sub = new ClientSubscription(pair, tenor, profile, depth, comp, throttle, wantViews);
        if (!s.subscribe(sub)) {
            error(c, s, "LIMIT", "too many subscriptions (max " + ClientSession.MAX_SUBSCRIPTIONS + ")", "subscribe");
            return;
        }
        long key = sub.isSpot() ? index.spot(pair) : index.resolve(pair, tenor);
        w.reset().beginObject().field("type", "subscribed").field("pair", sub.pairName()).field("tenor", tenor)
                .field("profile", profile.name()).field("depth", depth).field("composition", comp)
                .field("throttleMs", throttle / 1_000_000).field("views", wantViews)
                .field("available", key != InstrumentKey.NONE);
        if (!sub.isSpot()) {
            // the date it will be once a book exists, so the UI can show it while waiting
            w.field("valueDate", Dates.toIsoString(index.valueDate(pair, TenorCodes.parse(tenor))));
        }
        c.send(w.endObject().toString());
    }

    private void unsubscribe(NioServer.Connection c, ClientSession s, Map<String, Object> m) {
        int pair = parsePair(m);
        String tenor = parseTenor(m);
        boolean was = s.unsubscribe(pair, tenor);
        c.send(w.reset().beginObject().field("type", "unsubscribed").field("pair", CcyPair.toString(pair))
                .field("tenor", tenor).field("was", was).endObject().toString());
    }

    private void forwards(NioServer.Connection c, ClientSession s, Map<String, Object> m) {
        int pair = parsePair(m);
        if (!s.entitlements().mayView(pair)) {
            error(c, s, "NOT_ENTITLED", "not entitled to " + CcyPair.toString(pair), "forwards");
            return;
        }
        FilterProfile profile = profile(c, s, m, "forwards");
        if (profile == null) {
            return;
        }
        long throttle = Math.max(GRID_MIN_THROTTLE_NANOS, JsonReader.num(m, "throttleMs", 0) * 1_000_000);
        GridSubscription g = new GridSubscription(pair, profile, throttle);
        if (!s.watchGrid(g)) {
            error(c, s, "LIMIT", "too many subscriptions (max " + ClientSession.MAX_SUBSCRIPTIONS + ")", "forwards");
            return;
        }
        w.reset().beginObject().field("type", "forwards").field("pair", g.pairName()).field("profile", profile.name())
                .field("throttleMs", throttle / 1_000_000).name("tenors").beginArray();
        for (TenorLadder.Point p : index.ladder(pair).points()) {
            w.value(p.label());
        }
        c.send(w.endArray().endObject().toString());
    }

    private void unforwards(NioServer.Connection c, ClientSession s, Map<String, Object> m) {
        int pair = parsePair(m);
        boolean was = s.unwatchGrid(pair);
        c.send(w.reset().beginObject().field("type", "unforwards").field("pair", CcyPair.toString(pair))
                .field("was", was).endObject().toString());
    }

    /** The requested (or default) profile if the client may use it; null after sending the error. */
    private FilterProfile profile(NioServer.Connection c, ClientSession s, Map<String, Object> m, String op) {
        Entitlements e = s.entitlements();
        FilterProfile profile = e.defaultProfile();
        String p = JsonReader.str(m, "profile", null);
        if (p != null) {
            try {
                profile = FilterProfile.valueOf(p.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                error(c, s, "BAD_REQUEST", "unknown profile " + p, op);
                return null;
            }
        }
        if (profile == null || !e.mayUse(profile)) {
            error(c, s, "NOT_ENTITLED", "profile " + p + " not allowed", op);
            return null;
        }
        return profile;
    }

    private void pairs(NioServer.Connection c, ClientSession s) {
        TreeSet<String> names = new TreeSet<>();
        for (Integer pair : index.pairs()) {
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

    /** Canonical tenor code ("SP", "1M"...), spot if absent. */
    private static String parseTenor(Map<String, Object> m) {
        String t = JsonReader.str(m, "tenor", null);
        if (t == null || t.isEmpty()) {
            return "SP";
        }
        Tenor tenor;
        try {
            tenor = TenorCodes.parse(t);
        } catch (IllegalArgumentException e) {
            throw new JsonException("unknwon tenor " + t);
        }
        if (tenor.unit() == Tenor.Unit.BROKEN || tenor.isPreSpot()) {
            // ON / TN books exist but are swaps territory; the trader view only does spot and after
            throw new JsonException("tenor " + t + " not supported here");
        }
        return tenor.code();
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

    public long viewsSent() {
        return viewsSent;
    }

    public long gridsSent() {
        return gridsSent;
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
        return "clients=" + conns.size() + " books=" + index.bookCount() + " applied=" + messagesApplied + " sent=" + booksSent
                + " views=" + viewsSent + " grids=" + gridsSent
                + " deferred=" + deferred + " authFailures=" + authFailures + " mirrorGaps=" + mirror.gaps();
    }
}
