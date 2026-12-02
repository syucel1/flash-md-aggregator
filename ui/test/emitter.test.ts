import { test } from "node:test";
import assert from "node:assert/strict";
import { Emitter } from "../src/emitter.js";

test("on / emit / off, and a throwing listener doesn't stop the others", () => {
  const e = new Emitter<{ a: number; b: string }>();
  const got: string[] = [];
  const off = e.on("a", (n) => got.push(`a${n}`));
  e.on("a", () => {
    throw new Error("boom");
  });
  e.on("a", (n) => got.push(`second${n}`));
  e.on("b", (s) => got.push(s));
  const err = console.error;
  console.error = () => {};
  try {
    e.emit("a", 1);
  } finally {
    console.error = err;
  }
  e.emit("b", "x");
  off();
  e.emit("a", 2);
  assert.deepEqual(got, ["a1", "second1", "x", "second2"]);
  assert.equal(e.count("a"), 2);
  assert.equal(e.count("b"), 1);
});
