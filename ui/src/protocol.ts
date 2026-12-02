// Wire protocol of the md-gateway WebSocket (see GatewayCore.java). Prices are strings at the
// pair's scale, sizes whole base currency units.

export type FilterProfile = "DISPLAY" | "EFFECTIVE" | "FIRM_ONLY";

export const PROFILES: readonly FilterProfile[] = ["DISPLAY", "EFFECTIVE", "FIRM_ONLY"];

export interface Contribution {
  /** source name, e.g. "LSEG" or "360T:BankA" */
  s: string;
  /** size from this source under the subscribed profile */
  q: number;
  /** comma separated flags: FA, LL, IND, OFF, DUP */
  f?: string;
}

export interface Level {
  px: string;
  qty: number;
  c?: Contribution[];
}

export interface BookMsg {
  type: "book";
  pair: string;
  instrument: string;
  /** book version, increases with every change the gateway saw */
  v: number;
  /** engine timestamp, epoch nanos */
  ts: number;
  synced: boolean;
  crossed: boolean;
  halted: boolean;
  profile: FilterProfile;
  bid: string | null;
  ask: string | null;
  mid: string | null;
  bids: Level[];
  asks: Level[];
}

export interface HelloMsg {
  type: "hello";
  server: string;
  protocol: number;
  auth: "required" | "none";
}

export interface AuthenticatedMsg {
  type: "authenticated";
  user: string;
  composition: boolean;
  maxDepth: number;
  profiles: FilterProfile[];
}

export interface SubscribedMsg {
  type: "subscribed";
  pair: string;
  profile: FilterProfile;
  depth: number;
  composition: boolean;
  throttleMs: number;
  available: boolean;
}

export interface UnsubscribedMsg {
  type: "unsubscribed";
  pair: string;
  was: boolean;
}

export interface PairsMsg {
  type: "pairs";
  pairs: string[];
}

export interface PongMsg {
  type: "pong";
  id: number;
  ts: number;
}

export interface StatusMsg {
  type: "status";
  books: number;
  gaps: number;
  clients: number;
  ts: number;
}

export type ErrorCode =
  | "BAD_REQUEST"
  | "NOT_AUTHENTICATED"
  | "AUTH_FAILED"
  | "NOT_ENTITLED"
  | "UNKNOWN_OP"
  | "LIMIT";

export interface ErrorMsg {
  type: "error";
  code: ErrorCode;
  message: string;
  ref?: string;
}

export type ServerMsg =
  | BookMsg
  | HelloMsg
  | AuthenticatedMsg
  | SubscribedMsg
  | UnsubscribedMsg
  | PairsMsg
  | PongMsg
  | StatusMsg
  | ErrorMsg;

export interface SubscribeRequest {
  op: "subscribe";
  pair: string;
  depth?: number;
  profile?: FilterProfile;
  composition?: boolean;
  throttleMs?: number;
}

export type ClientMsg =
  | { op: "auth"; token: string }
  | SubscribeRequest
  | { op: "unsubscribe"; pair: string }
  | { op: "pairs" }
  | { op: "ping"; id: number };

const KNOWN_TYPES = new Set([
  "book", "hello", "authenticated", "subscribed", "unsubscribed", "pairs", "pong", "status", "error",
]);

/** Parses a server frame; null for anything that isn't a message we know (logged by the caller). */
export function parseServerMsg(text: string): ServerMsg | null {
  let v: unknown;
  try {
    v = JSON.parse(text);
  } catch {
    return null;
  }
  if (typeof v !== "object" || v === null || Array.isArray(v)) {
    return null;
  }
  const t = (v as { type?: unknown }).type;
  if (typeof t !== "string" || !KNOWN_TYPES.has(t)) {
    return null;
  }
  if (t === "book") {
    const b = v as Partial<BookMsg>;
    if (typeof b.pair !== "string" || !Array.isArray(b.bids) || !Array.isArray(b.asks)) {
      return null;
    }
  }
  return v as ServerMsg;
}

/** Contribution flags as a set. */
export function flagsOf(c: Contribution): Set<string> {
  return new Set(c.f ? c.f.split(",") : []);
}
