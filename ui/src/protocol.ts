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
  /** "SP" or the tenor the subscription asked for ("1M") */
  tenor?: string;
  /** ISO date the book settles on */
  valueDate?: string;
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
  tenor?: string;
  views?: boolean;
  /** forwards only: the date the tenor resolves to today */
  valueDate?: string;
}

export interface UnsubscribedMsg {
  type: "unsubscribed";
  pair: string;
  tenor?: string;
  was: boolean;
}

/** One side of a sweep or combined view: what filling the band costs, and how much of it fills. */
export interface FillSide {
  vwap: string | null;
  worst: string | null;
  filled: number;
}

/** Best and second best single LP that can do the whole band. */
export interface FullAmountSide {
  px: string | null;
  src: string | null;
  px2: string | null;
  src2: string | null;
}

export interface ViewBand {
  size: number;
  sweep: { bid: FillSide; ask: FillSide };
  fa: { bid: FullAmountSide; ask: FullAmountSide };
  combined: { bid: FillSide; ask: FillSide };
}

/** Engine price-for-size views of a subscribed instrument (subscribe with views:true). */
export interface ViewsMsg {
  type: "views";
  pair: string;
  tenor: string;
  bands: ViewBand[];
}

export interface GridRow {
  /** "1M", or an ISO date for a broken date somebody streams */
  tenor: string;
  valueDate: string;
  bid: string | null;
  ask: string | null;
  /** signed pips, "+12.3" */
  bidPts: string | null;
  askPts: string | null;
  /** sources at the top of the outright book; 0 for interpolated rows */
  sources: number;
  /** nobody streams this date: points interpolated from the neighbours, prices built on spot */
  interp: boolean;
}

export interface FwdGridMsg {
  type: "fwdgrid";
  pair: string;
  tradeDate: string;
  profile: FilterProfile;
  spot: { valueDate: string; bid: string | null; ask: string | null };
  rows: GridRow[];
}

export interface ForwardsMsg {
  type: "forwards";
  pair: string;
  profile: FilterProfile;
  throttleMs: number;
  tenors: string[];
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
  | ViewsMsg
  | FwdGridMsg
  | ForwardsMsg
  | { type: "unforwards"; pair: string; was: boolean }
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
  /** spot when absent */
  tenor?: string;
  views?: boolean;
}

export interface ForwardsRequest {
  op: "forwards";
  pair: string;
  profile?: FilterProfile;
  throttleMs?: number;
}

export type ClientMsg =
  | { op: "auth"; token: string }
  | SubscribeRequest
  | { op: "unsubscribe"; pair: string; tenor?: string }
  | ForwardsRequest
  | { op: "unforwards"; pair: string }
  | { op: "pairs" }
  | { op: "ping"; id: number };

const KNOWN_TYPES = new Set([
  "book", "hello", "authenticated", "subscribed", "unsubscribed", "pairs", "pong", "status", "error",
  "views", "fwdgrid", "forwards", "unforwards",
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
  if (t === "views" && !Array.isArray((v as Partial<ViewsMsg>).bands)) {
    return null;
  }
  if (t === "fwdgrid" && !Array.isArray((v as Partial<FwdGridMsg>).rows)) {
    return null;
  }
  return v as ServerMsg;
}

/** Spot is "SP" on the wire; anything else is a forward tenor. */
export function isSpot(tenor: string | undefined): boolean {
  return tenor === undefined || tenor === "" || tenor === "SP";
}

/** Same key the gateway uses: "EURUSD" for spot, "EURUSD.1M" for a forward. */
export function streamKey(pair: string, tenor?: string): string {
  return isSpot(tenor) ? pair : `${pair}.${tenor}`;
}

/** Contribution flags as a set. */
export function flagsOf(c: Contribution): Set<string> {
  return new Set(c.f ? c.f.split(",") : []);
}
