import { test } from "node:test";
import assert from "node:assert/strict";
import {
  DEFAULT_SETTINGS,
  MAX_PANELS,
  StorageLike,
  load,
  panelKey,
  parsePanelSpec,
  sanitise,
  save,
} from "../src/settings.js";

class MemStorage implements StorageLike {
  data = new Map<string, string>();
  getItem(k: string): string | null {
    return this.data.get(k) ?? null;
  }
  setItem(k: string, v: string): void {
    this.data.set(k, v);
  }
}

test("defaults when nothing stored, storage missing or broken", () => {
  assert.deepEqual(load(null), DEFAULT_SETTINGS);
  assert.deepEqual(load(new MemStorage()), DEFAULT_SETTINGS);
  const broken: StorageLike = {
    getItem: () => {
      throw new Error("SecurityError");
    },
    setItem: () => {
      throw new Error("QuotaExceeded");
    },
  };
  assert.deepEqual(load(broken), DEFAULT_SETTINGS);
  assert.equal(save(broken, DEFAULT_SETTINGS), false);
});

test("round trip", () => {
  const st = new MemStorage();
  const s = load(st);
  s.panels = [
    { kind: "ladder", pair: "AUDUSD", tenor: "3M", profile: "FIRM_ONLY", depth: 5, composition: false, throttleMs: 250, bands: "fa" },
    { kind: "forwards", pair: "AUDUSD", tenor: "SP", profile: "EFFECTIVE", depth: 10, composition: false, throttleMs: 500, bands: null },
  ];
  s.compact = true;
  assert.equal(save(st, s), true);
  assert.deepEqual(load(st), s);
  assert.notStrictEqual(load(st).panels, DEFAULT_SETTINGS.panels, "defaults never shared by reference");
});

test("sanitising whatever was stored", () => {
  const s = sanitise({
    panels: [
      { pair: "eur/usd", profile: "BOGUS", depth: 500, throttleMs: 1 },
      { pair: "EURUSD" },
      { pair: "nope" },
      "junk",
      ...Array.from({ length: 20 }, (_, i) => ({ pair: "USD" + String.fromCharCode(65 + i).repeat(3) })),
    ],
    sweepSizes: [5e6, -1, "x", 1e6, 5e6],
    compact: "yes",
    extra: 1,
  });
  assert.equal(s.panels.length, MAX_PANELS);
  assert.deepEqual(s.panels[0], {
    kind: "ladder", pair: "EURUSD", tenor: "SP", profile: "EFFECTIVE", depth: 50, composition: true, throttleMs: 20, bands: null,
  });
  assert.deepEqual(s.sweepSizes, [1e6, 5e6]);
  assert.equal(s.compact, false);
  assert.deepEqual(sanitise("garbage"), DEFAULT_SETTINGS);
});

test("panels from before forwards come back as spot ladders, and the same pair can be on several", () => {
  const s = sanitise({
    panels: [
      { pair: "EURUSD", profile: "DISPLAY", depth: 5, composition: true, throttleMs: 100 },
      { kind: "ladder", pair: "EURUSD", tenor: "1m", bands: "sweep" },
      { kind: "forwards", pair: "EURUSD", tenor: "3M", bands: "sweep" },
      { kind: "ladder", pair: "EURUSD", tenor: "1M" },
      { kind: "ladder", pair: "GBPUSD", tenor: "ON", bands: "nope" },
    ],
  });
  assert.deepEqual(s.panels.map(panelKey), ["EURUSD", "EURUSD.1M", "EURUSD:fwd", "GBPUSD"]);
  assert.equal(s.panels[1]?.bands, "sweep");
  assert.equal(s.panels[2]?.tenor, "SP", "grids have no tenor");
  assert.equal(s.panels[2]?.bands, null);
  assert.equal(s.panels[2]?.throttleMs, 500);
  assert.equal(s.panels[3]?.tenor, "SP", "ON isn't offered");
});

test("the add box", () => {
  assert.deepEqual(parsePanelSpec("eurusd"), { kind: "ladder", pair: "EURUSD", tenor: "SP" });
  assert.deepEqual(parsePanelSpec(" eur/usd  3m "), { kind: "ladder", pair: "EURUSD", tenor: "3M" });
  assert.deepEqual(parsePanelSpec("USDJPY spot"), { kind: "ladder", pair: "USDJPY", tenor: "SP" });
  assert.deepEqual(parsePanelSpec("USDJPY fwd"), { kind: "forwards", pair: "USDJPY", tenor: "SP" });
  assert.deepEqual(parsePanelSpec("USDJPY grid"), { kind: "forwards", pair: "USDJPY", tenor: "SP" });
  assert.equal(parsePanelSpec("USDJPY 3Q"), null);
  assert.equal(parsePanelSpec("USDJPY 1M extra"), null);
  assert.equal(parsePanelSpec("EUR"), null);
});
