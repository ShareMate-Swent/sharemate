// Co-authored-by: OpenAI Codex <noreply@openai.com>
const assert = require("node:assert/strict");
const { createHash } = require("node:crypto");
const { test } = require("node:test");
const { reserveNormalizationAttempt } = require("./ingredient-normalization-budget");

const DAY = "2026-12-06";
const START = Date.parse(`${DAY}T23:57:00Z`);
const USER = "user";
const USER_ID = createHash("sha256").update(USER).digest("hex");
const row = (count, lastAcceptedAt = START) => ({ day: DAY, count, lastAcceptedAt });

function fakeFirestore(t, stored = {}, failAt) {
  const tx = {
    getAll: t.mock.fn(async (...refs) => {
      if (failAt === "read") throw new Error("Read failed");
      return refs.map(ref => ({ exists: Object.hasOwn(stored, ref), data: () => stored[ref] }));
    }),
    set: t.mock.fn(),
  };
  const db = {
    collection: t.mock.fn(() => ({ doc: id => id })),
    runTransaction: t.mock.fn(async callback => {
      if (failAt === "start") throw new Error("Firestore unavailable");
      const accepted = await callback(tx);
      if (failAt === "commit") throw new Error("Commit failed");
      return accepted;
    }),
  };
  return { db, tx };
}

test("reads both counters and queues both writes inside one transaction", async t => {
  const { db, tx } = fakeFirestore(t, {
    [USER_ID]: row(1n, BigInt(START)),
    project: row(14n, BigInt(START)),
  });
  assert.equal(await reserveNormalizationAttempt(db, USER, START + 30000), true);
  assert.equal(db.runTransaction.mock.callCount(), 1);
  assert.deepEqual(db.collection.mock.calls[0].arguments, ["ingredientNormalizationBudgets"]);
  assert.deepEqual(tx.getAll.mock.calls[0].arguments, [USER_ID, "project"]);
  assert.deepEqual(tx.set.mock.calls.map(call => call.arguments), [
    [USER_ID, row(2, START + 30000)], ["project", row(15, START + 30000)],
  ]);
});

test("creates both missing counters with one reservation", async t => {
  const { db, tx } = fakeFirestore(t);
  assert.equal(await reserveNormalizationAttempt(db, USER, START), true);
  assert.deepEqual(tx.set.mock.calls.map(call => call.arguments), [
    [USER_ID, row(1)], ["project", row(1)],
  ]);
});

test("a Firestore retry rechecks both counters after a concurrent reservation", async t => {
  const first = fakeFirestore(t, { project: row(14, START - 30000) });
  const retry = fakeFirestore(t, { project: row(15) });
  first.db.runTransaction = async callback => {
    assert.equal(await callback(first.tx), true);
    return callback(retry.tx);
  };
  assert.equal(await reserveNormalizationAttempt(first.db, USER, START), false);
  assert.equal(first.tx.set.mock.callCount(), 2);
  assert.equal(retry.tx.set.mock.callCount(), 0);
});

test("refused and corrupt budgets leave both counters untouched", async t => {
  const cases = [
    [{ [USER_ID]: row(2), project: row(2) }, START + 30000],
    [{ project: row(15) }, START + 30000],
    [{ project: row(1) }, START + 29999],
    [{ project: row(1) }, START - 1],
    [{ [USER_ID]: row("1") }, START + 30000],
    [{ project: row(0) }, START + 30000],
    [{ project: row(16) }, START + 30000],
    [{ project: row(1, -1) }, START + 30000],
    [{ project: row(1, 8640000000000001) }, START + 30000],
    [{ project: { ...row(1), day: "2026-12-05" } }, START + 30000],
  ];
  for (const [stored, now] of cases) {
    const { db, tx } = fakeFirestore(t, stored);
    assert.equal(await reserveNormalizationAttempt(db, USER, now), false);
    assert.equal(tx.set.mock.callCount(), 0);
  }
});

test("resets the UTC day only after the project cooldown", async t => {
  const last = Date.parse(`${DAY}T23:59:50Z`);
  const { db, tx } = fakeFirestore(t, { [USER_ID]: row(2, last), project: row(15, last) });
  assert.equal(await reserveNormalizationAttempt(db, USER, last + 29999), false);
  assert.equal(tx.set.mock.callCount(), 0);
  assert.equal(await reserveNormalizationAttempt(db, USER, last + 30000), true);
  const reset = { day: "2026-12-07", count: 1, lastAcceptedAt: last + 30000 };
  assert.deepEqual(tx.set.mock.calls.map(call => call.arguments), [
    [USER_ID, reset], ["project", reset],
  ]);
});

test("invalid caller arguments and Firestore failures return false", async t => {
  const { db } = fakeFirestore(t);
  for (const [uid, now] of [[null, START], ["", START], [USER, NaN], [USER, -1], [USER, 1.5],
    [USER, 8640000000000001]]) {
    assert.equal(await reserveNormalizationAttempt(db, uid, now), false);
  }
  assert.equal(db.runTransaction.mock.callCount(), 0);
  for (const failAt of ["start", "read", "commit"]) {
    const failing = fakeFirestore(t, {}, failAt);
    assert.equal(await reserveNormalizationAttempt(failing.db, USER, START), false, failAt);
  }
});
