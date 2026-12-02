// One WebSocket to the gateway, kept alive: reconnect with backoff, re-authenticate,
// re-subscribe, measure round trip time. Panels talk to this, never to the socket.

import { Emitter } from "./emitter.js";
import {
  AuthenticatedMsg,
  BookMsg,
  ClientMsg,
  ErrorMsg,
  ForwardsMsg,
  ForwardsRequest,
  FwdGridMsg,
  ServerMsg,
  StatusMsg,
  SubscribeRequest,
  SubscribedMsg,
  ViewsMsg,
  isSpot,
  parseServerMsg,
  streamKey,
} from "./protocol.js";

/** The bits of the browser WebSocket we use, so tests can hand in a fake. */
export interface SocketLike {
  readonly readyState: number;
  send(data: string): void;
  close(code?: number, reason?: string): void;
  onopen: ((ev: unknown) => void) | null;
  onmessage: ((ev: { data: unknown }) => void) | null;
  onclose: ((ev: { code: number; reason: string }) => void) | null;
  onerror: ((ev: unknown) => void) | null;
}

export type SocketFactory = (url: string) => SocketLike;

export type ConnState = "connecting" | "authenticating" | "live" | "down";

export interface ConnectionEvents extends Record<string, unknown> {
  state: ConnState;
  book: BookMsg;
  views: ViewsMsg;
  fwdgrid: FwdGridMsg;
  forwards: ForwardsMsg;
  authenticated: AuthenticatedMsg;
  subscribed: SubscribedMsg;
  error: ErrorMsg;
  status: StatusMsg;
  rtt: number;
  closed: { code: number; reason: string };
}

export interface Timers {
  now(): number;
  setTimeout(fn: () => void, ms: number): unknown;
  clearTimeout(handle: unknown): void;
  setInterval(fn: () => void, ms: number): unknown;
  clearInterval(handle: unknown): void;
}

export const browserTimers: Timers = {
  now: () => Date.now(),
  setTimeout: (fn, ms) => setTimeout(fn, ms),
  clearTimeout: (h) => clearTimeout(h as ReturnType<typeof setTimeout>),
  setInterval: (fn, ms) => setInterval(fn, ms),
  clearInterval: (h) => clearInterval(h as ReturnType<typeof setInterval>),
};

export interface ConnectionOptions {
  url: string;
  token?: string | null;
  socketFactory: SocketFactory;
  timers?: Timers;
  /** first retry delay; doubles up to maxBackoffMs, with +-20% jitter */
  baseBackoffMs?: number;
  maxBackoffMs?: number;
  pingEveryMs?: number;
  random?: () => number;
}

const OPEN = 1;

/** Close codes after which retrying with the same token is pointless. */
const FATAL_CLOSE = new Set([1008]);

export class Connection extends Emitter<ConnectionEvents> {
  private socket: SocketLike | null = null;
  private stateValue: ConnState = "down";
  private readonly subs = new Map<string, SubscribeRequest>();
  private readonly grids = new Map<string, ForwardsRequest>();
  private readonly timers: Timers;
  private reconnectHandle: unknown = null;
  private pingHandle: unknown = null;
  private attempt = 0;
  private pingId = 0;
  private readonly pingsInFlight = new Map<number, number>();
  private stopped = true;
  private token: string | null;
  private lastAuth: AuthenticatedMsg | null = null;
  private recievedFrames = 0;
  private droppedFrames = 0;

  constructor(private readonly opts: ConnectionOptions) {
    super();
    this.timers = opts.timers ?? browserTimers;
    this.token = opts.token ?? null;
  }

  get state(): ConnState {
    return this.stateValue;
  }

  get user(): AuthenticatedMsg | null {
    return this.lastAuth;
  }

  get stats(): { received: number; dropped: number; subscriptions: number; attempt: number } {
    return { received: this.recievedFrames, dropped: this.droppedFrames, subscriptions: this.subs.size + this.grids.size, attempt: this.attempt };
  }

  start(): void {
    this.stopped = false;
    this.open();
  }

  stop(): void {
    this.stopped = true;
    this.clearTimers();
    if (this.socket) {
      const s = this.socket;
      this.socket = null;
      s.onclose = null;
      s.close(1000, "bye");
    }
    this.setState("down");
  }

  setToken(token: string | null): void {
    this.token = token;
    if (this.stateValue !== "down" || this.stopped) {
      return;
    }
    this.attempt = 0;
    this.open();
  }

  /** Remembered and replayed after every reconnect. One per pair and tenor, like the gateway. */
  subscribe(req: Omit<SubscribeRequest, "op">): void {
    const r: SubscribeRequest = { op: "subscribe", ...req };
    this.subs.set(streamKey(req.pair, req.tenor), r);
    if (this.stateValue === "live") {
      this.send(r);
    }
  }

  unsubscribe(pair: string, tenor?: string): void {
    if (this.subs.delete(streamKey(pair, tenor)) && this.stateValue === "live") {
      this.send(tenor === undefined || isSpot(tenor) ? { op: "unsubscribe", pair } : { op: "unsubscribe", pair, tenor });
    }
  }

  /** Forwards grid of a pair; remembered like subscriptions. */
  watchForwards(req: Omit<ForwardsRequest, "op">): void {
    const r: ForwardsRequest = { op: "forwards", ...req };
    this.grids.set(req.pair, r);
    if (this.stateValue === "live") {
      this.send(r);
    }
  }

  unwatchForwards(pair: string): void {
    if (this.grids.delete(pair) && this.stateValue === "live") {
      this.send({ op: "unforwards", pair });
    }
  }

  subscriptions(): SubscribeRequest[] {
    return [...this.subs.values()];
  }

  private open(): void {
    if (this.socket) {
      const old = this.socket;
      this.socket = null;
      old.onclose = null;
      old.close(1000, "reconnecting");
    }
    this.setState("connecting");
    let s: SocketLike;
    try {
      s = this.opts.socketFactory(this.opts.url);
    } catch (e) {
      console.warn("websocket constructor failed", e);
      this.scheduleReconnect();
      return;
    }
    this.socket = s;
    s.onopen = () => {
      if (this.socket !== s) {
        return;
      }
      this.setState("authenticating");
    };
    s.onmessage = (ev) => {
      if (this.socket !== s) {
        return;
      }
      this.onFrame(ev.data);
    };
    s.onclose = (ev) => {
      if (this.socket !== s) {
        return;
      }
      this.socket = null;
      this.clearPing();
      this.emit("closed", { code: ev.code, reason: ev.reason });
      this.setState("down");
      if (FATAL_CLOSE.has(ev.code) && this.token !== null) {
        // auth problem: wait for a new token rather than hammering the gateway
        return;
      }
      this.scheduleReconnect();
    };
    s.onerror = () => {
      // onclose follows and does the work
    };
  }

  private onFrame(data: unknown): void {
    if (typeof data !== "string") {
      this.droppedFrames++;
      return;
    }
    const msg = parseServerMsg(data);
    if (!msg) {
      this.droppedFrames++;
      return;
    }
    this.recievedFrames++;
    this.handle(msg);
  }

  private handle(msg: ServerMsg): void {
    switch (msg.type) {
      case "hello":
        if (msg.auth === "required") {
          if (this.token) {
            this.send({ op: "auth", token: this.token });
          } else {
            this.emit("error", { type: "error", code: "NOT_AUTHENTICATED", message: "no token: sign in first" });
          }
        }
        return;
      case "authenticated":
        this.lastAuth = msg;
        this.attempt = 0;
        this.setState("live");
        this.emit("authenticated", msg);
        for (const r of this.subs.values()) {
          this.send(r);
        }
        for (const r of this.grids.values()) {
          this.send(r);
        }
        this.startPing();
        return;
      case "book":
        this.emit("book", msg);
        return;
      case "views":
        this.emit("views", msg);
        return;
      case "fwdgrid":
        this.emit("fwdgrid", msg);
        return;
      case "forwards":
        this.emit("forwards", msg);
        return;
      case "subscribed":
        this.emit("subscribed", msg);
        return;
      case "pong": {
        const sent = this.pingsInFlight.get(msg.id);
        if (sent !== undefined) {
          this.pingsInFlight.delete(msg.id);
          this.emit("rtt", this.timers.now() - sent);
        }
        return;
      }
      case "status":
        this.emit("status", msg);
        return;
      case "error":
        this.emit("error", msg);
        return;
      default:
        return;
    }
  }

  private send(m: ClientMsg): void {
    if (this.socket && this.socket.readyState === OPEN) {
      this.socket.send(JSON.stringify(m));
    }
  }

  /** Next retry delay for the current attempt (exposed for tests). */
  backoffMs(attempt: number): number {
    const base = this.opts.baseBackoffMs ?? 500;
    const max = this.opts.maxBackoffMs ?? 10_000;
    const raw = Math.min(max, base * 2 ** Math.min(attempt, 20));
    const jitter = 0.8 + 0.4 * (this.opts.random ?? Math.random)();
    return Math.round(raw * jitter);
  }

  private scheduleReconnect(): void {
    if (this.stopped || this.reconnectHandle !== null) {
      return;
    }
    const delay = this.backoffMs(this.attempt++);
    this.reconnectHandle = this.timers.setTimeout(() => {
      this.reconnectHandle = null;
      if (!this.stopped) {
        this.open();
      }
    }, delay);
  }

  private startPing(): void {
    this.clearPing();
    const every = this.opts.pingEveryMs ?? 5_000;
    const ping = () => {
      const id = ++this.pingId;
      this.pingsInFlight.set(id, this.timers.now());
      if (this.pingsInFlight.size > 10) {
        // old ones were lost with a previous socket; keep the map bounded
        const first = this.pingsInFlight.keys().next().value;
        if (first !== undefined) {
          this.pingsInFlight.delete(first);
        }
      }
      this.send({ op: "ping", id });
    };
    ping();
    this.pingHandle = this.timers.setInterval(ping, every);
  }

  private clearPing(): void {
    if (this.pingHandle !== null) {
      this.timers.clearInterval(this.pingHandle);
      this.pingHandle = null;
    }
  }

  private clearTimers(): void {
    this.clearPing();
    if (this.reconnectHandle !== null) {
      this.timers.clearTimeout(this.reconnectHandle);
      this.reconnectHandle = null;
    }
  }

  private setState(s: ConnState): void {
    if (s !== this.stateValue) {
      this.stateValue = s;
      this.emit("state", s);
    }
  }
}

/** ws(s)://host/ws for the page we were served from. */
export function gatewayUrl(loc: { protocol: string; host: string }): string {
  return `${loc.protocol === "https:" ? "wss" : "ws"}://${loc.host}/ws`;
}

/** Adapts the browser WebSocket to {@link SocketLike}. */
export function browserSocket(url: string): SocketLike {
  const ws = new WebSocket(url);
  const s: SocketLike = {
    get readyState() {
      return ws.readyState;
    },
    send: (d) => ws.send(d),
    close: (code, reason) => ws.close(code, reason),
    onopen: null,
    onmessage: null,
    onclose: null,
    onerror: null,
  };
  ws.onopen = (e) => s.onopen?.(e);
  ws.onmessage = (e) => s.onmessage?.({ data: e.data });
  ws.onclose = (e) => s.onclose?.({ code: e.code, reason: e.reason });
  ws.onerror = (e) => s.onerror?.(e);
  return s;
}
