import { test } from "node:test";
import assert from "node:assert/strict";
import { LadderModel, isWellOrdered, sourceShare, sweep } from "../src/ladder.js";
import { book, level, sample } from "./books.js";

test("rows carry cumulative size, bars and price parts", () => {
  const s = new LadderModel([1e6, 5e6]).apply(sample());
  assert.equal(s.spread, "0.5");
  assert.deepEqual(s.bids.map((r) => r.cum), [3_000_000, 6_000_000]);
  assert.deepEqual(s.asks.map((r) => r.cum), [2_000_000, 7_000_000]);
  assert.equal(s.asks[1]?.bar, 1);
  assert.equal(s.bids[0]?.bar, 0.6);
  assert.deepEqual(s.bids[0]?.parts, { big: "1.08", pips: "49", pipette: "5" });
  assert.equal(s.asks[0]?.allLastLook, true);
  assert.equal(s.bids[0]?.allLastLook, false);
  assert.equal(s.bids.every((r) => r.change === "none"), true, "first book has no flashes");
});

test("changes against the previous book", () => {
  const m = new LadderModel();
  m.apply(sample(1));
  const next = book(
    2,
    [level("1.084950", 4_000_000), level("1.084900", 1_000_000), level("1.084850", 2_000_000)],
    [level("1.085000", 2_000_000)],
  );
  const s = m.apply(next);
  assert.deepEqual(s.bids.map((r) => r.change), ["up", "down", "new"]);
  assert.deepEqual(s.asks.map((r) => r.change), ["none"]);
  m.reset();
  assert.equal(m.current, null);
  assert.deepEqual(m.apply(next).bids.map((r) => r.change), ["none", "none", "none"]);
});

test("sweep vwap", () => {
  const asks = [level("1.10", 1_000_000), level("1.20", 1_000_000)];
  assert.deepEqual(sweep(asks, 1_000_000), { size: 1_000_000, vwap: 1.1, worst: "1.10", filled: 1_000_000 });
  const two = sweep(asks, 2_000_000);
  assert.ok(two.vwap !== null && Math.abs(two.vwap - 1.15) < 1e-12);
  assert.equal(two.worst, "1.20");
  const tooBig = sweep(asks, 3_000_000);
  assert.equal(tooBig.vwap, null);
  assert.equal(tooBig.filled, 2_000_000);
  assert.equal(sweep([], 1).vwap, null);
});

test("source share", () => {
  const share = sourceShare(sample());
  assert.deepEqual(share.map((s) => s.source), ["LSEG", "360T:BankA"]);
  const lseg = share[0];
  assert.equal(lseg?.bidQty, 4_000_000);
  assert.equal(lseg?.askQty, 5_000_000);
  // touch: bid level 1m LSEG + 2m BankA, ask level 2m BankA -> LSEG 1/5
  assert.ok(lseg !== undefined && Math.abs(lseg.topShare - 0.2) < 1e-12);
  assert.ok(Math.abs((share[1]?.topShare ?? 0) - 0.8) < 1e-12);
  assert.deepEqual(sourceShare(book(1, [level("1.1", 1)], [])), [], "no composition, no shares");
});

test("ordering check", () => {
  assert.equal(isWellOrdered(sample()), true);
  assert.equal(isWellOrdered(book(1, [level("1.1", 1), level("1.2", 1)], [])), false);
  assert.equal(isWellOrdered(book(1, [], [level("1.2", 1), level("1.2", 1)])), false);
});

test("flags flow through", () => {
  const s = new LadderModel().apply(book(1, [level("1.1", 2, ["A", 1], ["B", 1, "DUP"])], []));
  assert.equal(s.bids[0]?.hasDuplicate, true);
  assert.equal(s.halted, false);
  assert.equal(new LadderModel().apply(book(1, [], [], { halted: true })).halted, true);
});
