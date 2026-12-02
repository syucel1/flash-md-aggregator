import { test } from "node:test";
import assert from "node:assert/strict";
import { flagsOf, parseServerMsg } from "../src/protocol.js";

test("accepts known message types", () => {
  const m = parseServerMsg('{"type":"pong","id":3,"ts":1}');
  assert.deepEqual(m, { type: "pong", id: 3, ts: 1 });
  const b = parseServerMsg('{"type":"book","pair":"EURUSD","bids":[],"asks":[]}');
  assert.equal(b?.type, "book");
});

test("rejects junk", () => {
  for (const s of ["", "nope", "[]", "null", '{"type":"frob"}', '{"no":"type"}', '{"type":"book","pair":1,"bids":[],"asks":[]}',
    '{"type":"book","pair":"EURUSD"}']) {
    assert.equal(parseServerMsg(s), null, s);
  }
});

test("flags", () => {
  assert.deepEqual([...flagsOf({ s: "x", q: 1, f: "FA,LL" })], ["FA", "LL"]);
  assert.equal(flagsOf({ s: "x", q: 1 }).size, 0);
});
