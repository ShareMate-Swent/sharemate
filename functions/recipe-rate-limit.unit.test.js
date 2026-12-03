// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { reserveRecipeRequest, recipeBudgetDocument } = require("./recipe-rate-limit");
const logger = require("firebase-functions/logger");
const start = Date.parse("2026-11-26T12:00:00Z");

function fixture({ useBigInt = true } = {}) {
  const records = new Map();
  const db = {
    collection(name) { assert.equal(name, "recipeRequestBudgets"); return { doc: id => ({ id }) }; },
    async runTransaction(run) {
      const writes = [];
      await run({
        get: async ref => ({ exists: records.has(ref.id), data: () => {
          const row = records.get(ref.id);
          const integer = value => useBigInt && typeof value === "number" && Number.isInteger(value) ? BigInt(value) : value;
          return row && { ...row, count: integer(row.count), lastAcceptedAt: integer(row.lastAcceptedAt) };
        } }),
        set: (ref, value) => writes.push([ref.id, value]),
      });
      writes.forEach(([id, value]) => records.set(id, value));
    },
  };
  return { db, records, record: uid => records.get(recipeBudgetDocument(db, uid).id) };
}

test("first request reserves once and exact 30-second boundary is accepted", async () => {
  const f = fixture();
  await reserveRecipeRequest(f.db, "alice", () => start);
  assert.deepEqual(f.record("alice"), { day: "2026-11-26", count: 1, lastAcceptedAt: start });
  for (const delta of [0, 29999])
    await assert.rejects(reserveRecipeRequest(f.db, "alice", () => start + delta), { code: "resource-exhausted" });
  assert.equal(f.record("alice").count, 1);
  await reserveRecipeRequest(f.db, "alice", () => start + 30000);
  assert.equal(f.record("alice").count, 2);
});

test("exactly ten daily requests are allowed and other UIDs have separate budgets", async () => {
  const f = fixture();
  for (let i = 0; i < 10; i++) await reserveRecipeRequest(f.db, "alice", () => start + i * 30000);
  await assert.rejects(reserveRecipeRequest(f.db, "alice", () => start + 10 * 30000), { code: "resource-exhausted" });
  await reserveRecipeRequest(f.db, "bob", () => start);
  assert.equal(f.record("alice").count, 10);
  assert.equal(f.record("bob").count, 1);
});

test("UTC calendar rollover resets allowance while preserving the cross-midnight cooldown", async () => {
  const f = fixture();
  const last = Date.parse("2026-11-26T23:59:50Z");
  for (let i = 0; i < 10; i++) await reserveRecipeRequest(f.db, "alice", () => last - (9 - i) * 30000);
  await assert.rejects(reserveRecipeRequest(f.db, "alice", () => Date.parse("2026-11-27T00:00:00Z")), { code: "resource-exhausted" });
  await reserveRecipeRequest(f.db, "alice", () => Date.parse("2026-11-27T00:00:20Z"));
  assert.deepEqual(f.record("alice"), { day: "2026-11-27", count: 1, lastAcceptedAt: last + 30000 });
});

test("clock rollback cannot reset a previously reserved day", async () => {
  const f = fixture();
  await reserveRecipeRequest(f.db, "alice", () => start);
  await assert.rejects(reserveRecipeRequest(f.db, "alice", () => start - 86400000), { code: "resource-exhausted" });
  assert.equal(f.record("alice").count, 1);
});

test("corrupt stored state fails closed and storage errors stay safe", async () => {
  for (const record of [{}, { day: "bad", count: 1, lastAcceptedAt: start },
    { day: "2026-11-26", count: -1, lastAcceptedAt: start },
    { day: "2026-11-26", count: 11, lastAcceptedAt: start }]) {
    const f = fixture(); f.records.set(recipeBudgetDocument(f.db, "alice").id, record);
    await assert.rejects(reserveRecipeRequest(f.db, "alice", () => start), { code: "internal" });
  }
  const f = fixture();
  f.db.runTransaction = async () => { throw Error("private-storage-details"); };
  await assert.rejects(reserveRecipeRequest(f.db, "alice", () => start), error =>
    error.code === "internal" && !JSON.stringify(error).includes("private-storage-details"));
});

test("transaction retries reevaluate the trusted clock and reserve only after commit", async () => {
  const f = fixture();
  let clockReads = 0;
  const commit = f.db.runTransaction;
  f.db.runTransaction = async run => {
    await run({ get: async () => ({ exists: false }), set: () => {} });
    await commit(run);
  };
  await reserveRecipeRequest(f.db, "alice", () => { clockReads++; return start + clockReads * 30000; });
  assert.equal(clockReads, 2);
  assert.equal(f.record("alice").count, 1);
  assert.equal(f.record("alice").lastAcceptedAt, start + 60000);
});

test("Number and BigInt reads enforce the same daily ceiling and UTC reset", async () => {
  for (const useBigInt of [false, true]) {
    const f = fixture({ useBigInt });
    for (let n = 0; n < 10; n++) await reserveRecipeRequest(f.db, "alice", () => start + n * 30000);
    await assert.rejects(reserveRecipeRequest(f.db, "alice", () => start + 300000), { code: "resource-exhausted" });
    assert.equal(f.record("alice").count, 10);
    await reserveRecipeRequest(f.db, "alice", () => start + 86400000);
    assert.deepEqual(f.record("alice"), { day: "2026-11-27", count: 1, lastAcceptedAt: start + 86400000 });
  }
});

test("mixed exact integer representations are accepted without resetting the allowance", async () => {
  for (const [count, lastAcceptedAt] of [[1n, start - 30000], [1, BigInt(start - 30000)]]) {
    const f = fixture({ useBigInt: false });
    f.records.set(recipeBudgetDocument(f.db, "alice").id, { day: "2026-11-26", count, lastAcceptedAt });
    await reserveRecipeRequest(f.db, "alice", () => start);
    assert.deepEqual(f.record("alice"), { day: "2026-11-26", count: 2, lastAcceptedAt: start });
  }
});

test("unsafe integers, coercible values and invalid stored metadata fail closed without writes", async () => {
  const invalid = [
    ...["1", true, null, undefined, 0, -1n, 11n, 1.5, NaN, Infinity, 9007199254740992n]
      .map(count => ({ day: "2026-11-26", count, lastAcceptedAt: start - 30000 })),
    ...[String(start), true, null, undefined, -1n, 0.5, NaN, Infinity, 9007199254740992n]
      .map(lastAcceptedAt => ({ day: "2026-11-26", count: 1, lastAcceptedAt })),
    { day: "2026-11-25", count: 1n, lastAcceptedAt: BigInt(start - 30000) },
  ];
  for (const useBigInt of [false, true]) {
    for (const row of invalid) {
      const f = fixture({ useBigInt });
      f.records.set(recipeBudgetDocument(f.db, "alice").id, row);
      await assert.rejects(reserveRecipeRequest(f.db, "alice", () => start), { code: "internal" });
      assert.strictEqual(f.record("alice"), row);
    }
  }
});

test("internal failures log one safe warning; quota rejections do not log", async t => {
  const warning = t.mock.method(logger, "warn", () => {});
  const invalid = fixture();
  invalid.records.set(recipeBudgetDocument(invalid.db, "private-uid").id, { private: "raw-value" });
  await assert.rejects(reserveRecipeRequest(invalid.db, "private-uid", () => start), { code: "internal" });
  const broken = fixture();
  broken.db.runTransaction = async () => { throw Error("private-storage-details"); };
  await assert.rejects(reserveRecipeRequest(broken.db, "private-uid", () => start), { code: "internal" });
  assert.deepEqual(warning.mock.calls.map(call => call.arguments),
    [["Recipe quota reservation failed."], ["Recipe quota reservation failed."]]);
  const valid = fixture();
  await reserveRecipeRequest(valid.db, "private-uid", () => start);
  await assert.rejects(reserveRecipeRequest(valid.db, "private-uid", () => start), { code: "resource-exhausted" });
  assert.equal(warning.mock.callCount(), 2);
});
