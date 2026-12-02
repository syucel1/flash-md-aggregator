import { test } from "node:test";
import assert from "node:assert/strict";
import { ForwardGridModel, midPoints, tenths } from "../src/fwdGrid.js";
import { FwdGridMsg, GridRow } from "../src/protocol.js";

function row(tenor: string, valueDate: string, bidPts: string | null, askPts: string | null, interp = false): GridRow {
  return { tenor, valueDate, bid: null, ask: null, bidPts, askPts, sources: interp ? 0 : 2, interp };
}

function grid(tradeDate: string, rows: GridRow[]): FwdGridMsg {
  return {
    type: "fwdgrid",
    pair: "EURUSD",
    tradeDate,
    profile: "EFFECTIVE",
    spot: { valueDate: "2026-12-04", bid: "1.084950", ask: "1.085000" },
    rows,
  };
}

test("points strings to tenths and mids", () => {
  assert.equal(tenths("+12.3"), 123);
  assert.equal(tenths("-0.4"), -4);
  assert.equal(tenths("0.0"), 0);
  assert.equal(tenths("7"), 70);
  assert.equal(tenths("-"), null);
  assert.equal(tenths(null), null);
  assert.equal(midPoints("+2.8", "+3.0"), "+2.9");
  assert.equal(midPoints("+2.8", "+3.1"), "+2.95");
  assert.equal(midPoints("-0.4", "+0.1"), "-0.15");
  assert.equal(midPoints("-0.1", "+0.1"), "0.0");
  assert.equal(midPoints("+0.0", "+0.1"), "+0.05");
  assert.equal(midPoints(null, "+1.0"), null);
});

test("changes against the previous grid, reset at the roll", () => {
  const m = new ForwardGridModel();
  const a = m.apply(grid("2026-12-02", [row("1W", "2026-12-11", "+0.8", "+1.0", true), row("1M", "2027-01-04", "+2.8", "+3.0")]));
  assert.deepEqual(a.lines.map((l) => l.change), ["new", "new"]);
  assert.equal(a.liveRows, 1);
  assert.equal(a.lines[1]?.midPts, "+2.9");

  const b = m.apply(grid("2026-12-02", [row("1W", "2026-12-11", "+0.8", "+1.0", true), row("1M", "2027-01-04", "+3.0", "+3.2")]));
  assert.deepEqual(b.lines.map((l) => l.change), ["none", "up"]);
  const c = m.apply(grid("2026-12-02", [row("1W", "2026-12-11", null, null, true), row("1M", "2027-01-04", "+2.9", "+3.0")]));
  assert.deepEqual(c.lines.map((l) => l.change), ["none", "down"]);

  // next day the 1M is a new date: nothing flashes as up / down
  const d = m.apply(grid("2026-12-03", [row("1M", "2027-01-05", "+1.0", "+1.2")]));
  assert.deepEqual(d.lines.map((l) => l.change), ["new"]);
  assert.equal(d.spotBid, "1.084950");
});
