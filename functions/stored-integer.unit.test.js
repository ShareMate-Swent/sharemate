// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { storedInteger } = require("./stored-integer");

test("safe integer boundaries are accepted as Number and BigInt", () => {
  for (const value of [Number.MIN_SAFE_INTEGER, -1, 0, 1, Number.MAX_SAFE_INTEGER]) {
    assert.equal(storedInteger(value), value);
    assert.equal(storedInteger(BigInt(value)), value);
  }
});

test("unsafe integers and non-integer primitives are rejected directly", () => {
  for (const value of [2 ** 53, -(2 ** 53), 2n ** 53n, -(2n ** 53n),
    "1", true, null, undefined, {}, 1.5, NaN, Infinity, -Infinity, Symbol("private")]) {
    assert.throws(() => storedInteger(value), { message: "Invalid stored integer" });
  }
});
