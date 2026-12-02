// Ladder model: what one depth panel shows, derived from consecutive books. Pure (no DOM), so
// all the trader-visible maths is unit tested: cumulative size, sweep VWAP, change flashes,
// per source share.

import { BookMsg, Contribution, Level, flagsOf } from "./protocol.js";
import { compare, displayPrice, parseDecimal, spreadPips, splitPrice, PriceParts } from "./decimal.js";

export type Change = "none" | "up" | "down" | "new";

export interface Row {
  px: string;
  parts: PriceParts;
  qty: number;
  /** total size from the top of the side down to and including this level */
  cum: number;
  /** 0..1 of the largest level on either side, for the size bar */
  bar: number;
  change: Change;
  contributions: Contribution[];
  /** level made up only of last look liquidity */
  allLastLook: boolean;
  /** at least one contribution is flagged duplicate */
  hasDuplicate: boolean;
}

export interface SweepResult {
  size: number;
  /** volume weighted price as a number for display only; null if the side can't fill it */
  vwap: number | null;
  /** worst level touched */
  worst: string | null;
  filled: number;
}

export interface LadderState {
  pair: string;
  version: number;
  synced: boolean;
  crossed: boolean;
  halted: boolean;
  bid: string | null;
  ask: string | null;
  spread: string | null;
  bids: Row[];
  asks: Row[];
  sweeps: { bid: SweepResult[]; ask: SweepResult[] };
  sourceShare: SourceShare[];
}

export interface SourceShare {
  source: string;
  bidQty: number;
  askQty: number;
  /** share of top-of-book size, 0..1, across both sides */
  topShare: number;
}

export class LadderModel {
  private prevBids = new Map<string, number>();
  private prevAsks = new Map<string, number>();
  private state: LadderState | null = null;

  constructor(readonly sweepSizes: readonly number[] = [1e6, 5e6, 10e6]) {}

  get current(): LadderState | null {
    return this.state;
  }

  /** New book in, new state out. The previous book is only used for change flashes. */
  apply(book: BookMsg): LadderState {
    const maxQty = Math.max(1, ...book.bids.map((l) => l.qty), ...book.asks.map((l) => l.qty));
    const bids = this.rows(book.bids, this.prevBids, maxQty, book.pair);
    const asks = this.rows(book.asks, this.prevAsks, maxQty, book.pair);
    this.prevBids = new Map(book.bids.map((l) => [l.px, l.qty]));
    this.prevAsks = new Map(book.asks.map((l) => [l.px, l.qty]));
    this.state = {
      pair: book.pair,
      version: book.v,
      synced: book.synced,
      crossed: book.crossed,
      halted: book.halted,
      bid: book.bid,
      ask: book.ask,
      spread: spreadPips(book.bid, book.ask, book.pair),
      bids,
      asks,
      sweeps: {
        // selling sweeps the bids, buying sweeps the asks
        bid: this.sweepSizes.map((s) => sweep(book.bids, s)),
        ask: this.sweepSizes.map((s) => sweep(book.asks, s)),
      },
      sourceShare: sourceShare(book),
    };
    return this.state;
  }

  reset(): void {
    this.prevBids.clear();
    this.prevAsks.clear();
    this.state = null;
  }

  private rows(levels: Level[], prev: Map<string, number>, maxQty: number, pair: string): Row[] {
    let cum = 0;
    const firstBook = prev.size === 0;
    return levels.map((l) => {
      cum += l.qty;
      const before = prev.get(l.px);
      let change: Change = "none";
      if (!firstBook) {
        if (before === undefined) {
          change = "new";
        } else if (l.qty > before) {
          change = "up";
        } else if (l.qty < before) {
          change = "down";
        }
      }
      const contributions = l.c ?? [];
      return {
        px: l.px,
        parts: splitPrice(displayPrice(l.px, pair), pair),
        qty: l.qty,
        cum,
        bar: l.qty / maxQty,
        change,
        contributions,
        allLastLook: contributions.length > 0 && contributions.every((c) => flagsOf(c).has("LL")),
        hasDuplicate: contributions.some((c) => flagsOf(c).has("DUP")),
      };
    });
  }
}

/**
 * Walks one side from the top until {@code size} is filled. Sweepable assumption: a level can be
 * partially taken. Full amount streams can't really be swept like this - the composition shows
 * which levels are full amount (FA) so the trader can judge.
 */
export function sweep(levels: Level[], size: number): SweepResult {
  let left = size;
  let notional = 0;
  let worst: string | null = null;
  for (const l of levels) {
    if (left <= 0) {
      break;
    }
    const take = Math.min(left, l.qty);
    if (take <= 0) {
      continue;
    }
    notional += take * Number(l.px);
    left -= take;
    worst = l.px;
  }
  const filled = size - left;
  return { size, vwap: left > 0 || filled === 0 ? null : notional / filled, worst, filled };
}

/** Size per source on each side, and share of the touch (best level both sides). */
export function sourceShare(book: BookMsg): SourceShare[] {
  const m = new Map<string, SourceShare>();
  const get = (s: string): SourceShare => {
    let v = m.get(s);
    if (!v) {
      v = { source: s, bidQty: 0, askQty: 0, topShare: 0 };
      m.set(s, v);
    }
    return v;
  };
  for (const l of book.bids) {
    for (const c of l.c ?? []) {
      get(c.s).bidQty += c.q;
    }
  }
  for (const l of book.asks) {
    for (const c of l.c ?? []) {
      get(c.s).askQty += c.q;
    }
  }
  const tops = [book.bids[0], book.asks[0]].filter((l): l is Level => l !== undefined);
  const topTotal = tops.reduce((a, l) => a + (l.c ?? []).reduce((b, c) => b + c.q, 0), 0);
  if (topTotal > 0) {
    for (const l of tops) {
      for (const c of l.c ?? []) {
        get(c.s).topShare += c.q / topTotal;
      }
    }
  }
  return [...m.values()].sort((a, b) => b.bidQty + b.askQty - (a.bidQty + a.askQty) || a.source.localeCompare(b.source));
}

/** Sanity check the UI does before drawing: bids descending, asks ascending. */
export function isWellOrdered(book: BookMsg): boolean {
  for (let i = 1; i < book.bids.length; i++) {
    const a = book.bids[i - 1];
    const b = book.bids[i];
    if (a && b && compare(parseDecimal(a.px), parseDecimal(b.px)) <= 0) {
      return false;
    }
  }
  for (let i = 1; i < book.asks.length; i++) {
    const a = book.asks[i - 1];
    const b = book.asks[i];
    if (a && b && compare(parseDecimal(a.px), parseDecimal(b.px)) >= 0) {
      return false;
    }
  }
  return true;
}
