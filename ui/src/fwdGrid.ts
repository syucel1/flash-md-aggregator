// Forwards grid model: rows from the gateway's fwdgrid message, plus what changed since the last
// one (so the view can flash a tick) and a mid in points. Points arrive formatted ("+12.3"), the
// grid only ever needs them to one more decimal for the mid, so they're handled as integer
// tenths of a pip rather than floats.

import { Change } from "./ladder.js";
import { FwdGridMsg, GridRow } from "./protocol.js";

export interface GridLine {
  tenor: string;
  valueDate: string;
  bid: string | null;
  ask: string | null;
  bidPts: string | null;
  askPts: string | null;
  midPts: string | null;
  sources: number;
  interp: boolean;
  /** of the mid points against the previous grid */
  change: Change;
}

export interface GridState {
  pair: string;
  tradeDate: string;
  spotDate: string;
  spotBid: string | null;
  spotAsk: string | null;
  lines: GridLine[];
  liveRows: number;
}

/** "+12.3" -> 123 (tenths of a pip); null if it isn't a points string. */
export function tenths(pts: string | null): number | null {
  if (pts === null) {
    return null;
  }
  const m = /^([+-]?)(\d+)(?:\.(\d))?$/.exec(pts.trim());
  if (!m || m[2] === undefined) {
    return null;
  }
  const v = Number(m[2]) * 10 + Number(m[3] ?? "0");
  return m[1] === "-" ? -v : v;
}

/** Mid of two points values, "+12.35" style (two decimals only when it's a half pipette). */
export function midPoints(bidPts: string | null, askPts: string | null): string | null {
  const b = tenths(bidPts);
  const a = tenths(askPts);
  if (b === null || a === null) {
    return null;
  }
  const twentieths = b + a; // mid in 1/20 pip
  const abs = Math.abs(twentieths);
  const sign = twentieths > 0 ? "+" : twentieths < 0 ? "-" : "";
  const whole = Math.floor(abs / 20);
  const rest = abs % 20; // in 1/20 pip -> two decimals of a pip
  const dec = rest % 2 === 0 ? String(rest / 2) : String(rest * 5).padStart(2, "0");
  return `${sign}${whole}.${dec}`;
}

export class ForwardGridModel {
  private prevMid = new Map<string, number>();
  private tradeDate = "";

  apply(msg: FwdGridMsg): GridState {
    if (msg.tradeDate !== this.tradeDate) {
      // new day: yesterday's 1M is a different date, comparing them would flash every row
      this.prevMid.clear();
      this.tradeDate = msg.tradeDate;
    }
    const lines = msg.rows.map((r) => this.line(r));
    return {
      pair: msg.pair,
      tradeDate: msg.tradeDate,
      spotDate: msg.spot.valueDate,
      spotBid: msg.spot.bid,
      spotAsk: msg.spot.ask,
      lines,
      liveRows: msg.rows.filter((r) => !r.interp).length,
    };
  }

  reset(): void {
    this.prevMid.clear();
    this.tradeDate = "";
  }

  private line(r: GridRow): GridLine {
    const mid = midPoints(r.bidPts, r.askPts);
    const t = tenths2(mid);
    const key = r.valueDate;
    const prev = this.prevMid.get(key);
    let change: Change = "none";
    if (t !== null) {
      change = prev === undefined ? "new" : t > prev ? "up" : t < prev ? "down" : "none";
      this.prevMid.set(key, t);
    } else {
      this.prevMid.delete(key);
    }
    return {
      tenor: r.tenor,
      valueDate: r.valueDate,
      bid: r.bid,
      ask: r.ask,
      bidPts: r.bidPts,
      askPts: r.askPts,
      midPts: mid,
      sources: r.sources,
      interp: r.interp,
      change,
    };
  }
}

/** "+12.35" -> 1235 (hundredths), for comparing mids. */
function tenths2(s: string | null): number | null {
  if (s === null) {
    return null;
  }
  const m = /^([+-]?)(\d+)\.(\d{1,2})$/.exec(s);
  if (!m || m[2] === undefined || m[3] === undefined) {
    return null;
  }
  const v = Number(m[2]) * 100 + Number(m[3].padEnd(2, "0"));
  return m[1] === "-" ? -v : v;
}
