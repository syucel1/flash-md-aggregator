import { BookMsg, Level } from "../src/protocol.js";

export function level(px: string, qty: number, ...c: [string, number, string?][]): Level {
  const l: Level = { px, qty };
  if (c.length > 0) {
    l.c = c.map(([s, q, f]) => (f ? { s, q, f } : { s, q }));
  }
  return l;
}

export function book(v: number, bids: Level[], asks: Level[], extra: Partial<BookMsg> = {}): BookMsg {
  return {
    type: "book",
    pair: "EURUSD",
    instrument: "EURUSD.SP.20261204",
    v,
    ts: 0,
    synced: true,
    crossed: false,
    halted: false,
    profile: "DISPLAY",
    bid: bids[0]?.px ?? null,
    ask: asks[0]?.px ?? null,
    mid: null,
    bids,
    asks,
    ...extra,
  };
}

/** bids 1.08495 (LSEG 1m, BankA 2m LL) / 1.08490 (LSEG 3m); asks 1.08500 (BankA 2m) / 1.08505 (LSEG 5m) */
export function sample(v = 1): BookMsg {
  return book(
    v,
    [level("1.084950", 3_000_000, ["LSEG", 1_000_000], ["360T:BankA", 2_000_000, "FA,LL"]), level("1.084900", 3_000_000, ["LSEG", 3_000_000])],
    [level("1.085000", 2_000_000, ["360T:BankA", 2_000_000, "FA,LL"]), level("1.085050", 5_000_000, ["LSEG", 5_000_000])],
  );
}
