import { test } from "node:test";
import assert from "node:assert/strict";
import { age, pairLabel, parseQty, qty, rtt } from "../src/format.js";

test("sizes", () => {
  assert.equal(qty(1_000_000), "1m");
  assert.equal(qty(2_500_000), "2.5m");
  assert.equal(qty(1_250_000), "1.25m");
  assert.equal(qty(500_000), "500k");
  assert.equal(qty(1_500), "1.5k");
  assert.equal(qty(999), "999");
  assert.equal(qty(1_250_000_000), "1.25bn");
  assert.equal(qty(-3_000_000), "-3m");
});

test("parse sizes", () => {
  assert.equal(parseQty("1m"), 1_000_000);
  assert.equal(parseQty(" 2.5M "), 2_500_000);
  assert.equal(parseQty("500k"), 500_000);
  assert.equal(parseQty("1bn"), 1_000_000_000);
  assert.equal(parseQty("250"), 250);
  assert.equal(parseQty("0"), null);
  assert.equal(parseQty("lots"), null);
});

test("ages, rtt, labels", () => {
  assert.equal(age(10_000, 10_500), "now");
  assert.equal(age(0, 42_000), "42s");
  assert.equal(age(0, 3 * 60_000 + 5_000), "3m");
  assert.equal(age(0, 2 * 3_600_000), "2h");
  assert.equal(age(5_000, 0), "now", "clock skew is not negative time");
  assert.equal(rtt(12.4), "12 ms");
  assert.equal(rtt(1_234), "1.2 s");
  assert.equal(pairLabel("eurusd"), "EUR/USD");
  assert.equal(pairLabel("EUR/USD"), "EUR/USD");
  assert.equal(pairLabel("XAU"), "XAU");
});
