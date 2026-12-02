import { test } from "node:test";
import assert from "node:assert/strict";
import { DEFAULT_SETTINGS, MAX_PANELS, StorageLike, load, sanitise, save } from "../src/settings.js";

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
  s.panels = [{ pair: "AUDUSD", profile: "FIRM_ONLY", depth: 5, composition: false, throttleMs: 250 }];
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
  assert.deepEqual(s.panels[0], { pair: "EURUSD", profile: "EFFECTIVE", depth: 50, composition: true, throttleMs: 20 });
  assert.deepEqual(s.sweepSizes, [1e6, 5e6]);
  assert.equal(s.compact, false);
  assert.deepEqual(sanitise("garbage"), DEFAULT_SETTINGS);
});
