import { test } from "node:test";
import assert from "node:assert/strict";
import { bandRows, runnerUp } from "../src/bands.js";
import { ViewsMsg } from "../src/protocol.js";

const fill = (vwap: string | null, filled: number) => ({ vwap, worst: vwap, filled });

const msg: ViewsMsg = {
  type: "views",
  pair: "EURUSD",
  tenor: "SP",
  bands: [
    {
      size: 1_000_000,
      sweep: { bid: fill("1.084950", 1e6), ask: fill("1.085000", 1e6) },
      fa: {
        bid: { px: "1.084940", src: "LSEG", px2: null, src2: null },
        ask: { px: "1.085010", src: "360T:BankA", px2: "1.085020", src2: "LSEG" },
      },
      combined: { bid: fill("1.084950", 1e6), ask: fill("1.085000", 1e6) },
    },
    {
      size: 5_000_000,
      sweep: { bid: fill("1.084930", 5e6), ask: fill("1.085010", 2.5e6) },
      fa: {
        bid: { px: null, src: null, px2: null, src2: null },
        ask: { px: null, src: null, px2: null, src2: null },
      },
      combined: { bid: fill("1.084935", 5e6), ask: fill(null, 0) },
    },
  ],
};

test("sweep rows: spread only when both sides fill", () => {
  const rows = bandRows(msg, "sweep");
  assert.equal(rows.length, 2);
  assert.equal(rows[0]?.label, "1m");
  assert.equal(rows[0]?.bid.px, "1.084950");
  assert.equal(rows[0]?.spread, "0.5");
  assert.equal(rows[1]?.ask.partial, true);
  assert.equal(rows[1]?.ask.note, "2.5m of 5m");
  assert.equal(rows[1]?.spread, null);
});

test("full amount rows name the LP", () => {
  const rows = bandRows(msg, "fa");
  assert.equal(rows[0]?.ask.note, "360T:BankA");
  assert.equal(rows[0]?.spread, "0.7");
  assert.equal(rows[1]?.bid.px, null);
  assert.equal(runnerUp(msg.bands[0]!, "ask"), "2nd 1.085020 LSEG");
  assert.equal(runnerUp(msg.bands[0]!, "bid"), null);
});

test("combined with an empty side", () => {
  const rows = bandRows(msg, "combined");
  assert.equal(rows[1]?.bid.px, "1.084935");
  assert.equal(rows[1]?.ask.px, null);
  assert.equal(rows[1]?.spread, null);
});
