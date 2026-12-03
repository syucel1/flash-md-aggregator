import { test } from "node:test";
import assert from "node:assert/strict";
import { Connection, SocketLike, Timers, gatewayUrl } from "../src/connection.js";

class FakeSocket implements SocketLike {
  readyState = 0;
  sent: unknown[] = [];
  closedWith: number | null = null;
  onopen: ((ev: unknown) => void) | null = null;
  onmessage: ((ev: { data: unknown }) => void) | null = null;
  onclose: ((ev: { code: number; reason: string }) => void) | null = null;
  onerror: ((ev: unknown) => void) | null = null;

  constructor(readonly url: string) {}

  send(data: string): void {
    this.sent.push(JSON.parse(data));
  }
  close(code?: number): void {
    this.closedWith = code ?? 1000;
    this.readyState = 3;
  }
  // test side
  open(): void {
    this.readyState = 1;
    this.onopen?.({});
  }
  receive(m: object): void {
    this.onmessage?.({ data: JSON.stringify(m) });
  }
  drop(code = 1006, reason = ""): void {
    this.readyState = 3;
    this.onclose?.({ code, reason });
  }
  ops(): string[] {
    return this.sent.map((m) => (m as { op: string }).op);
  }
}

class FakeTimers implements Timers {
  t = 0;
  private seq = 0;
  private readonly tasks = new Map<number, { at: number; fn: () => void; every: number | null }>();
  now(): number {
    return this.t;
  }
  setTimeout(fn: () => void, ms: number): unknown {
    const id = ++this.seq;
    this.tasks.set(id, { at: this.t + ms, fn, every: null });
    return id;
  }
  clearTimeout(h: unknown): void {
    this.tasks.delete(h as number);
  }
  setInterval(fn: () => void, ms: number): unknown {
    const id = ++this.seq;
    this.tasks.set(id, { at: this.t + ms, fn, every: ms });
    return id;
  }
  clearInterval(h: unknown): void {
    this.tasks.delete(h as number);
  }
  advance(ms: number): void {
    const end = this.t + ms;
    for (;;) {
      let next: [number, { at: number; fn: () => void; every: number | null }] | null = null;
      for (const e of this.tasks) {
        if (e[1].at <= end && (next === null || e[1].at < next[1].at)) {
          next = e;
        }
      }
      if (next === null) {
        break;
      }
      this.t = next[1].at;
      if (next[1].every === null) {
        this.tasks.delete(next[0]);
      } else {
        next[1].at += next[1].every;
      }
      next[1].fn();
    }
    this.t = end;
  }
  pending(): number {
    return this.tasks.size;
  }
}

function setup(token: string | null = null) {
  const sockets: FakeSocket[] = [];
  const timers = new FakeTimers();
  const conn = new Connection({
    url: "ws://gw/ws",
    token,
    socketFactory: (u) => {
      const s = new FakeSocket(u);
      sockets.push(s);
      return s;
    },
    timers,
    baseBackoffMs: 100,
    maxBackoffMs: 1_000,
    pingEveryMs: 1_000,
    random: () => 0.5,
  });
  const states: string[] = [];
  conn.on("state", (s) => states.push(s));
  return { conn, sockets, timers, states };
}

const last = <T>(a: T[]): T => {
  const v = a[a.length - 1];
  assert.ok(v !== undefined);
  return v;
};

test("no-auth gateway: live after authenticated, subscriptions replayed, books emitted", () => {
  const { conn, sockets, states } = setup();
  conn.subscribe({ pair: "EURUSD", depth: 5 });
  conn.start();
  const s = last(sockets);
  assert.equal(s.url, "ws://gw/ws");
  s.open();
  s.receive({ type: "hello", server: "gw", protocol: 1, auth: "none" });
  assert.deepEqual(s.ops(), []);
  s.receive({ type: "authenticated", user: "anonymous", composition: true, maxDepth: 20, profiles: ["DISPLAY"] });
  assert.deepEqual(states, ["connecting", "authenticating", "live"]);
  assert.deepEqual(s.ops(), ["subscribe", "ping"]);
  assert.deepEqual(s.sent[0], { op: "subscribe", pair: "EURUSD", depth: 5 });

  const books: string[] = [];
  conn.on("book", (b) => books.push(`${b.pair}@${b.v}`));
  s.receive({ type: "book", pair: "EURUSD", v: 7, bids: [], asks: [] });
  s.onmessage?.({ data: "garbage" });
  s.onmessage?.({ data: new ArrayBuffer(2) });
  assert.deepEqual(books, ["EURUSD@7"]);
  assert.equal(conn.stats.dropped, 2);
  assert.equal(conn.user?.user, "anonymous");

  conn.subscribe({ pair: "GBPUSD" });
  conn.unsubscribe("EURUSD");
  conn.unsubscribe("EURUSD");
  assert.deepEqual(s.ops().slice(2), ["subscribe", "unsubscribe"]);
});

test("token is sent when the gateway asks for auth", () => {
  const { conn, sockets } = setup("tok123");
  const errors: string[] = [];
  conn.on("error", (e) => errors.push(e.code));
  conn.start();
  const s = last(sockets);
  s.open();
  s.receive({ type: "hello", server: "gw", protocol: 1, auth: "required" });
  assert.deepEqual(s.sent, [{ op: "auth", token: "tok123" }]);

  const { conn: anon, sockets: as2 } = setup(null);
  const anonErrors: string[] = [];
  anon.on("error", (e) => anonErrors.push(e.code));
  anon.start();
  last(as2).open();
  last(as2).receive({ type: "hello", server: "gw", protocol: 1, auth: "required" });
  assert.deepEqual(anonErrors, ["NOT_AUTHENTICATED"]);
  assert.deepEqual(errors, []);
});

test("reconnects with backoff and resubscribes", () => {
  const { conn, sockets, timers } = setup();
  conn.subscribe({ pair: "EURUSD" });
  conn.start();
  let s = last(sockets);
  s.open();
  s.receive({ type: "authenticated", user: "a", composition: true, maxDepth: 20, profiles: [] });
  s.drop(1006);
  assert.equal(conn.state, "down");
  assert.equal(sockets.length, 1);
  timers.advance(99);
  assert.equal(sockets.length, 1, "100ms backoff, jitter 1.0 with random 0.5");
  timers.advance(1);
  assert.equal(sockets.length, 2);
  // fails again before opening: 200 ms next
  last(sockets).drop(1006);
  timers.advance(199);
  assert.equal(sockets.length, 2);
  timers.advance(1);
  assert.equal(sockets.length, 3);
  s = last(sockets);
  s.open();
  s.receive({ type: "authenticated", user: "a", composition: true, maxDepth: 20, profiles: [] });
  assert.deepEqual(s.ops(), ["subscribe", "ping"]);
  assert.equal(conn.stats.attempt, 0, "reset once live");
});

test("backoff is capped and jittered", () => {
  const { conn } = setup();
  assert.equal(conn.backoffMs(0), 100);
  assert.equal(conn.backoffMs(3), 800);
  assert.equal(conn.backoffMs(10), 1_000);
  const jittered = new Connection({ url: "x", socketFactory: () => new FakeSocket("x"), baseBackoffMs: 1000, random: () => 0 });
  assert.equal(jittered.backoffMs(0), 800);
});

test("policy close with a token stops retrying until a new token arrives", () => {
  const { conn, sockets, timers } = setup("bad");
  conn.start();
  last(sockets).open();
  last(sockets).drop(1008, "authentication failed");
  timers.advance(60_000);
  assert.equal(sockets.length, 1);
  conn.setToken("good");
  assert.equal(sockets.length, 2);
});

test("ping measures round trip", () => {
  const { conn, sockets, timers } = setup();
  const rtts: number[] = [];
  conn.on("rtt", (ms) => rtts.push(ms));
  conn.start();
  const s = last(sockets);
  s.open();
  s.receive({ type: "authenticated", user: "a", composition: true, maxDepth: 20, profiles: [] });
  timers.advance(30);
  s.receive({ type: "pong", id: 1, ts: 0 });
  timers.advance(1_000);
  assert.deepEqual(s.ops(), ["ping", "ping"]);
  timers.advance(5);
  s.receive({ type: "pong", id: 2, ts: 0 });
  s.receive({ type: "pong", id: 99, ts: 0 });
  assert.deepEqual(rtts, [30, 35], "second ping left at t=1000, pong at t=1035");
});

test("stop closes and cancels timers", () => {
  const { conn, sockets, timers } = setup();
  conn.start();
  const s = last(sockets);
  s.open();
  s.receive({ type: "authenticated", user: "a", composition: true, maxDepth: 20, profiles: [] });
  conn.stop();
  assert.equal(s.closedWith, 1000);
  assert.equal(timers.pending(), 0);
  timers.advance(10_000);
  assert.equal(sockets.length, 1);
  assert.equal(conn.state, "down");
});

test("events from a replaced socket are ignored", () => {
  const { conn, sockets } = setup("t1");
  conn.start();
  const old = last(sockets);
  old.open();
  conn.stop();
  conn.start();
  const books: number[] = [];
  conn.on("book", (b) => books.push(b.v));
  old.receive({ type: "book", pair: "EURUSD", v: 1, bids: [], asks: [] });
  old.drop(1006);
  assert.deepEqual(books, []);
  assert.equal(conn.state, "connecting");
});

test("gateway url follows the page", () => {
  assert.equal(gatewayUrl({ protocol: "https:", host: "md.example.com" }), "wss://md.example.com/ws");
  assert.equal(gatewayUrl({ protocol: "http:", host: "localhost:8080" }), "ws://localhost:8080/ws");
});

test("spot and forward of a pair are separate subscriptions; grids are replayed too", () => {
  const { conn, sockets } = setup();
  conn.subscribe({ pair: "EURUSD" });
  conn.subscribe({ pair: "EURUSD", tenor: "1M", views: true });
  conn.subscribe({ pair: "EURUSD", tenor: "1M", views: false }); // replaces the one above
  conn.watchForwards({ pair: "EURUSD", profile: "EFFECTIVE" });
  conn.start();
  const s = last(sockets);
  s.open();
  s.receive({ type: "hello", server: "gw", protocol: 1, auth: "none" });
  s.receive({ type: "authenticated", user: "anonymous", composition: true, maxDepth: 20, profiles: ["EFFECTIVE"] });
  assert.deepEqual(s.ops().filter((o) => o !== "ping"), ["subscribe", "subscribe", "forwards"]);
  assert.equal((s.sent[1] as { views: boolean }).views, false);
  assert.equal(conn.stats.subscriptions, 3);

  const grids: unknown[] = [];
  const views: unknown[] = [];
  conn.on("fwdgrid", (g) => grids.push(g));
  conn.on("views", (v) => views.push(v));
  s.receive({ type: "fwdgrid", pair: "EURUSD", tradeDate: "2026-12-02", profile: "EFFECTIVE",
    spot: { valueDate: "2026-12-04", bid: null, ask: null }, rows: [] });
  s.receive({ type: "views", pair: "EURUSD", tenor: "1M", bands: [] });
  s.receive({ type: "views", pair: "EURUSD", tenor: "1M" }); // malformed: dropped
  assert.equal(grids.length, 1);
  assert.equal(views.length, 1);

  conn.unsubscribe("EURUSD", "1M");
  conn.unwatchForwards("EURUSD");
  conn.unwatchForwards("EURUSD"); // twice: one message only
  const noPings = s.sent.filter((m) => (m as { op: string }).op !== "ping");
  assert.deepEqual(noPings.slice(3), [{ op: "unsubscribe", pair: "EURUSD", tenor: "1M" }, { op: "unforwards", pair: "EURUSD" }]);
  assert.deepEqual(conn.subscriptions().map((r) => r.tenor ?? "SP"), ["SP"]);
});
