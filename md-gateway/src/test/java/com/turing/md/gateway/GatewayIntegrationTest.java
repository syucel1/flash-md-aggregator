package com.turing.md.gateway;

import com.turing.md.common.CcyPair;
import com.turing.md.common.Dates;
import com.turing.md.common.InstrumentKey;
import com.turing.md.common.SourceRegistry;
import com.turing.md.common.calendar.HolidayCalendars;
import com.turing.md.common.calendar.TenorCodes;
import com.turing.md.common.calendar.TenorSet;
import com.turing.md.common.time.EpochClock;
import com.turing.md.gateway.auth.Jwt;
import com.turing.md.gateway.market.InstrumentIndex;
import com.turing.md.gateway.market.MarketBooksAccess;
import com.turing.md.gateway.session.SourceNames;
import com.turing.md.transport.MdPublisher;
import com.turing.md.transport.Streams;
import com.turing.md.transport.inmem.InMemoryTransport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real sockets: gateway thread + in-memory md.aggregated + the JDK WebSocket / HTTP clients. */
class GatewayIntegrationTest {

    private static final byte[] SECRET = "integration-test-secret-0123456789".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path ui;

    private final InMemoryTransport transport = new InMemoryTransport();
    private final MdPublisher agg = transport.publisher(Streams.aggregated(0));
    private final List<AutoCloseable> closeMe = new ArrayList<>();

    @AfterEach
    void tearDown() throws Exception {
        for (int i = closeMe.size() - 1; i >= 0; i--) {
            closeMe.get(i).close();
        }
    }

    private Gateway start(GatewayConfig cfg) throws Exception {
        Gateway g = new Gateway(cfg, transport, List.of(Streams.aggregated(0)), new SourceNames(new SourceRegistry()),
                EpochClock.system()).start();
        closeMe.add(g);
        return g;
    }

    private WsClient client(Gateway g, String query) throws Exception {
        WsClient c = new WsClient(g.port(), query);
        closeMe.add(c);
        return c;
    }

    @SuppressWarnings("unchecked")
    private static long bidQtyAt(Map<String, Object> book, int level) {
        List<Object> bids = (List<Object>) book.get("bids");
        return (Long) ((Map<String, Object>) bids.get(level)).get("qty");
    }

    @Test
    void openGatewayStreamsBooksAndConflates() throws Exception {
        agg.publish(Books.snapshot(1, 1_000_000));
        Gateway g = start(GatewayConfig.dev(0));
        WsClient c = client(g, "");
        assertEquals("none", c.awaitType("hello").get("auth"));
        assertEquals("anonymous", c.awaitType("authenticated").get("user"));

        c.send("{\"op\":\"subscribe\",\"pair\":\"EURUSD\",\"depth\":5,\"profile\":\"DISPLAY\",\"composition\":true,\"throttleMs\":300}");
        Map<String, Object> sub = c.awaitType("subscribed");
        assertEquals(300L, sub.get("throttleMs"));
        assertEquals(true, sub.get("available"));
        Map<String, Object> first = c.awaitType("book");
        assertEquals("1.084950", first.get("bid"));
        assertEquals(3_000_000L, bidQtyAt(first, 0));
        assertEquals(3_000_000L, bidQtyAt(first, 1));

        // 40 updates in a burst: the client gets the latest, not all 40
        for (int i = 1; i <= 40; i++) {
            agg.publish(Books.update(1 + i, i * 1_000_000L));
        }
        Map<String, Object> last = c.await(m -> "book".equals(m.get("type")) && bidQtyAt(m, 1) == 40_000_000L, 5_000);
        assertEquals(40_000_000L, bidQtyAt(last, 1));
        int booksSeen = 2; // first + last
        Map<String, Object> m;
        while ((m = c.messages.poll(400, TimeUnit.MILLISECONDS)) != null) {
            if ("book".equals(m.get("type"))) {
                booksSeen++;
            }
        }
        assertTrue(booksSeen <= 4, "conflated: saw " + booksSeen + " books for 41 changes");
        assertTrue(g.core().booksSent() <= 4);

        c.send("{\"op\":\"pairs\"}");
        assertEquals(List.of("EURUSD"), c.awaitType("pairs").get("pairs"));
        c.send("{\"op\":\"ping\",\"id\":42}");
        assertEquals(42L, c.awaitType("pong").get("id"));
        c.send("{\"op\":\"unsubscribe\",\"pair\":\"EURUSD\"}");
        assertEquals(true, c.awaitType("unsubscribed").get("was"));
    }

    @Test
    void jwtAuthAndEntitlements() throws Exception {
        agg.publish(Books.snapshot(1, 1_000_000));
        Gateway g = start(GatewayConfig.dev(0).withSecret(SECRET));
        Jwt jwt = new Jwt(SECRET, 30);
        long exp = System.currentTimeMillis() / 1000 + 600;

        WsClient anon = client(g, "");
        assertEquals("required", anon.awaitType("hello").get("auth"));
        anon.send("{\"op\":\"subscribe\",\"pair\":\"EURUSD\"}");
        assertEquals("NOT_AUTHENTICATED", anon.awaitType("error").get("code"));
        anon.send("{\"op\":\"auth\",\"token\":\"not.a.token\"}");
        assertEquals("AUTH_FAILED", anon.awaitType("error").get("code"));
        assertEquals(1008, anon.closed.get(5, TimeUnit.SECONDS).intValue());

        String token = jwt.sign("alice", exp, "GBPUSD,EURUSD", false, "EFFECTIVE");
        WsClient alice = client(g, "?token=" + token);
        Map<String, Object> auth = alice.awaitType("authenticated");
        assertEquals("alice", auth.get("user"));
        assertEquals(List.of("EFFECTIVE"), auth.get("profiles"));

        alice.send("{\"op\":\"subscribe\",\"pair\":\"USDJPY\"}");
        assertEquals("NOT_ENTITLED", alice.awaitType("error").get("code"));
        alice.send("{\"op\":\"subscribe\",\"pair\":\"EURUSD\",\"profile\":\"DISPLAY\"}");
        assertEquals("NOT_ENTITLED", alice.awaitType("error").get("code"));
        alice.send("{\"op\":\"subscribe\",\"pair\":\"EURUSD\",\"composition\":true,\"depth\":99}");
        Map<String, Object> sub = alice.awaitType("subscribed");
        assertEquals(false, sub.get("composition"), "not entitled to composition, silently off");
        assertEquals(10L, sub.get("depth"), "capped by entitlement default");
        Map<String, Object> book = alice.awaitType("book");
        assertEquals("EFFECTIVE", book.get("profile"));
        alice.send("{\"op\":\"frobnicate\"}");
        assertEquals("UNKNOWN_OP", alice.awaitType("error").get("code"));
        alice.send("this is not json");
        assertEquals("BAD_REQUEST", alice.awaitType("error").get("code"));
        assertEquals(1, g.core().authFailures());
    }

    @Test
    void unauthenticatedClientsAreDroppedAfterTheTimeout() throws Exception {
        Gateway g = start(GatewayConfig.dev(0).withSecret(SECRET).withTimeouts(15_000_000_000L, 45_000_000_000L, 300_000_000L));
        WsClient c = client(g, "");
        c.awaitType("hello");
        assertEquals(1008, c.closed.get(5, TimeUnit.SECONDS).intValue());
    }

    @Test
    void httpSideServesHealthStaticFilesAndRefusesPlainWs() throws Exception {
        Files.writeString(ui.resolve("index.html"), "<!doctype html><title>md</title>");
        Gateway g = start(GatewayConfig.dev(0).withStaticDir(ui));
        HttpClient http = HttpClient.newHttpClient();
        String base = "http://127.0.0.1:" + g.port();

        HttpResponse<String> health = http.send(HttpRequest.newBuilder(URI.create(base + "/health")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, health.statusCode());
        assertTrue(health.body().contains("\"status\":\"UP\""));

        HttpResponse<String> index = http.send(HttpRequest.newBuilder(URI.create(base + "/")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, index.statusCode());
        assertEquals("<!doctype html><title>md</title>", index.body());

        assertEquals(404, http.send(HttpRequest.newBuilder(URI.create(base + "/missing.js")).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode());
        assertEquals(426, http.send(HttpRequest.newBuilder(URI.create(base + "/ws")).build(),
                HttpResponse.BodyHandlers.discarding()).statusCode());
    }

    @Test
    void bookArrivesForALateSubscriberFromTheSnapshot() throws Exception {
        Gateway g = start(GatewayConfig.dev(0));
        WsClient c = client(g, "");
        c.awaitType("authenticated");
        c.send("{\"op\":\"subscribe\",\"pair\":\"EURUSD\"}");
        assertEquals(false, c.awaitType("subscribed").get("available"));
        agg.publish(Books.snapshot(1, 2_000_000));
        Map<String, Object> book = c.awaitType("book");
        assertEquals("EURUSD", book.get("pair"));
        assertEquals(true, book.get("synced"));
    }

    @SuppressWarnings("unchecked")
    @Test
    void forwardTenorsViewsAndTheGrid() throws Exception {
        int eurusd = CcyPair.parse("EURUSD");
        long ts = Instant.parse("2026-12-02T10:00:00Z").toEpochMilli() * 1_000_000L;
        InstrumentIndex dates = new InstrumentIndex(HolidayCalendars.bundled(), TenorSet.DEFAULT);
        dates.onBook(InstrumentKey.spot(eurusd, 20261204), ts);
        int oneM = dates.valueDate(eurusd, TenorCodes.parse("1M"));
        long spot = InstrumentKey.spot(eurusd, 20261204);
        long fwd = InstrumentKey.outright(eurusd, oneM);
        agg.publish(MarketBooksAccess.book(spot, 1_084_950, 1_085_000, ts));
        agg.publish(MarketBooksAccess.book(fwd, 1_085_230, 1_085_300, ts));

        Gateway g = start(GatewayConfig.dev(0).withForwardTenors(TenorSet.parse("1W,1M,3M")));
        WsClient c = client(g, "");
        c.awaitType("authenticated");

        c.send("{\"op\":\"subscribe\",\"pair\":\"EURUSD\",\"tenor\":\"M1\",\"views\":true,\"profile\":\"DISPLAY\"}");
        Map<String, Object> sub = c.awaitType("subscribed");
        assertEquals("1M", sub.get("tenor"));
        assertEquals(true, sub.get("available"));
        assertEquals(Dates.toIsoString(oneM), sub.get("valueDate"));
        Map<String, Object> book = c.awaitType("book");
        assertEquals("1M", book.get("tenor"));
        assertEquals("1.085230", book.get("bid"));

        agg.publish(MarketBooksAccess.views(fwd, 1));
        Map<String, Object> v = c.awaitType("views");
        assertEquals("1M", v.get("tenor"));
        assertEquals(2, ((List<Object>) v.get("bands")).size());

        c.send("{\"op\":\"forwards\",\"pair\":\"EURUSD\",\"profile\":\"DISPLAY\"}");
        Map<String, Object> ack = c.awaitType("forwards");
        assertEquals(List.of("SP", "1W", "1M", "3M"), ack.get("tenors"));
        Map<String, Object> grid = c.awaitType("fwdgrid");
        List<Object> rows = (List<Object>) grid.get("rows");
        assertEquals(3, rows.size());
        Map<String, Object> m1 = (Map<String, Object>) rows.get(1);
        assertEquals("1M", m1.get("tenor"));
        assertEquals("+2.8", m1.get("bidPts"));

        // spot moves: a new grid follows (the throttle is 250ms, so give it a moment)
        agg.publish(MarketBooksAccess.book(spot, 1_084_900, 1_085_000, ts));
        Map<String, Object> grid2 = c.await(m -> "fwdgrid".equals(m.get("type"))
                && "+3.3".equals(((Map<String, Object>) ((List<Object>) m.get("rows")).get(1)).get("bidPts")), 5_000);
        assertEquals("1.084900", ((Map<String, Object>) grid2.get("spot")).get("bid"));
        assertTrue(g.core().gridsSent() >= 2);

        c.send("{\"op\":\"subscribe\",\"pair\":\"EURUSD\",\"tenor\":\"TN\"}");
        assertEquals("BAD_REQUEST", c.awaitType("error").get("code"));
        c.send("{\"op\":\"unforwards\",\"pair\":\"EURUSD\"}");
        assertEquals(true, c.awaitType("unforwards").get("was"));
        c.send("{\"op\":\"unsubscribe\",\"pair\":\"EURUSD\",\"tenor\":\"1M\"}");
        assertEquals(true, c.awaitType("unsubscribed").get("was"));
    }
}
