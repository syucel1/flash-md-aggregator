import { test } from "node:test";
import assert from "node:assert/strict";
import { compare, displayPrice, format, parseDecimal, pipDecimals, rescale, spreadPips, splitPrice, subtract } from "../src/decimal.js";

test("parse and format round trip", () => {
  for (const s of ["1.08495", "0.00012", "-0.5", "151.250", "42", "0.0"]) {
    assert.equal(format(parseDecimal(s)), s);
  }
  assert.throws(() => parseDecimal("1.2.3"));
  assert.throws(() => parseDecimal("abc"));
});

test("subtract and compare across scales", () => {
  assert.equal(format(subtract(parseDecimal("1.0850"), parseDecimal("1.08495"))), "0.00005");
  assert.equal(compare(parseDecimal("1.1"), parseDecimal("1.10000")), 0);
  assert.equal(compare(parseDecimal("1.09"), parseDecimal("1.1")), -1);
  assert.equal(format(rescale(parseDecimal("1.5"), 3)), "1.500");
  assert.throws(() => rescale(parseDecimal("1.55"), 1));
});

test("pips", () => {
  assert.equal(pipDecimals("EURUSD"), 4);
  assert.equal(pipDecimals("USD/JPY"), 2);
  assert.equal(spreadPips("1.084950", "1.085000", "EURUSD"), "0.5");
  assert.equal(spreadPips("1.08490", "1.08510", "EURUSD"), "2.0");
  assert.equal(spreadPips("151.2500", "151.2620", "USDJPY"), "1.2");
  assert.equal(spreadPips("1.085000", "1.084950", "EURUSD"), "-0.5", "crossed books show negative");
  assert.equal(spreadPips("1.0849500", "1.0850049", "EURUSD"), "0.5", "rounds to pipettes");
  assert.equal(spreadPips(null, "1.1", "EURUSD"), null);
});

test("price split for the ladder", () => {
  assert.deepEqual(splitPrice("1.08495", "EURUSD"), { big: "1.08", pips: "49", pipette: "5" });
  assert.deepEqual(splitPrice("151.255", "USDJPY"), { big: "151.", pips: "25", pipette: "5" });
  assert.deepEqual(splitPrice("1.0849", "EURUSD"), { big: "1.08", pips: "49", pipette: "" });
  assert.deepEqual(splitPrice("42", "EURUSD"), { big: "42", pips: "", pipette: "" });
  assert.equal(displayPrice("1.084950", "EURUSD"), "1.08495");
  assert.equal(displayPrice("151.2500", "USDJPY"), "151.250");
});
