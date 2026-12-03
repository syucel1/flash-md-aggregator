// Size bands: the engine's price-for-size views (doc 03 §4) turned into table rows. Three ways to
// read a band, picked per panel:
//   sweep     - walk the sweepable book, VWAP of what fills
//   fa        - best single LP that does the whole amount on one ticket (and the runner up)
//   combined  - cheapest mix of the two
// The server sends prices as strings; nothing here does float arithmetic on a price.

import { spreadPips } from "./decimal.js";
import { qty } from "./format.js";
import { FillSide, FullAmountSide, ViewBand, ViewsMsg } from "./protocol.js";

export type BandMode = "sweep" | "fa" | "combined";

export const BAND_MODES: readonly BandMode[] = ["combined", "sweep", "fa"];

export const BAND_MODE_LABEL: Record<BandMode, string> = {
  combined: "best mix",
  sweep: "sweep",
  fa: "full amount",
};

export interface BandCell {
  px: string | null;
  /** who / how: "360T:BankA", "2.5m of 5m", "" */
  note: string;
  /** the band can't be filled in full on this side */
  partial: boolean;
}

export interface BandRow {
  size: number;
  label: string;
  bid: BandCell;
  ask: BandCell;
  /** "0.5", null when a side is missing */
  spread: string | null;
}

export function bandRows(v: ViewsMsg, mode: BandMode): BandRow[] {
  return v.bands.map((b) => row(b, mode, v.pair));
}

function row(b: ViewBand, mode: BandMode, pair: string): BandRow {
  let bid: BandCell;
  let ask: BandCell;
  if (mode === "fa") {
    bid = faCell(b.fa.bid);
    ask = faCell(b.fa.ask);
  } else {
    const sides = mode === "sweep" ? b.sweep : b.combined;
    bid = fillCell(sides.bid, b.size);
    ask = fillCell(sides.ask, b.size);
  }
  // a partial fill's VWAP isn't a price for the band; don't pretend there's a spread
  const spread = bid.partial || ask.partial ? null : spreadPips(bid.px, ask.px, pair);
  return { size: b.size, label: qty(b.size), bid, ask, spread };
}

function fillCell(s: FillSide, size: number): BandCell {
  if (s.vwap === null || s.filled <= 0) {
    return { px: null, note: "", partial: true };
  }
  const partial = s.filled < size;
  return { px: s.vwap, note: partial ? `${qty(s.filled)} of ${qty(size)}` : "", partial };
}

function faCell(s: FullAmountSide): BandCell {
  if (s.px === null) {
    return { px: null, note: "", partial: true };
  }
  return { px: s.px, note: s.src ?? "", partial: false };
}

/** Runner up of a full amount band, for the tooltip: "2nd 1.08501 LSEG". */
export function runnerUp(b: ViewBand, side: "bid" | "ask"): string | null {
  const s = b.fa[side];
  if (s.px2 === null) {
    return null;
  }
  return `2nd ${s.px2}${s.src2 ? ` ${s.src2}` : ""}`;
}
