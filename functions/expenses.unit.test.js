// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { recordExpense, recordManualDebt, recoverLegacyReceiptExpense } = require("./expenses");

// Deterministic transaction double; actual Firestore contention/auth are emulator tests.
function fixture() {
  const records = new Map([["households/home", { type: "SHARED", memberIds: ["author", "payer"] }]]);
  const reference = (path) => ({ path,
    collection: (name) => ({ doc: (id) => reference(`${path}/${name}/${id}`) }) });
  const creationTimes = new Map();
  const db = {
    doc: reference,
    collection: (name) => ({ doc: (id) => reference(`${name}/${id}`) }),
    runTransaction: async (run) => {
      const writes = [];
      const result = await run({
        get: async (ref) => ({
          data: () => records.get(ref.path),
          createTime: creationTimes.has(ref.path) ? { toMillis: () => creationTimes.get(ref.path) } : undefined,
        }),
        create: (ref, data) => {
          assert.equal(records.has(ref.path), false);
          writes.push([ref.path, data]);
        },
        set: (ref, data) => writes.push([ref.path, data]),
      });
      for (const [path, data] of writes) records.set(path, data);
      return result;
    },
  };
  const payload = { id: "operation", householdId: "home", paidBy: "author",
    totalAmountCents: "1000", shares: { author: "500", payer: "500" } };
  return { db, records, payload, creationTimes };
}

test("records only the canonical ledger fields and returns the original wire payload", async () => {
  const { db, records, payload } = fixture();
  assert.equal(await recordExpense(db, "author", payload), payload);
  assert.deepEqual(records.get("households/home/expenses/operation"), {
    ...payload, totalAmountCents: 1000n, shares: { author: 500n, payer: 500n },
  });
  assert.deepEqual(records.get("users/author/expenseSubmissions/operation"), { householdId: "home" });
  assert.deepEqual(records.get("households/home/financeMetadata/settlementRevision"), { lastExpenseId: "operation" });
  const size = records.size;
  await recordExpense(db, "author", payload);
  assert.equal(records.size, size);
  await assert.rejects(recordExpense(db, "author", { ...payload, paidBy: "payer" }), { code: "already-exists" });
  await assert.rejects(recordExpense(db, "payer", payload), { code: "already-exists" });
});

test("a member can record another member as payer without transferring retry ownership", async () => {
  const { db, records, payload } = fixture();
  const purchase = { ...payload, paidBy: "payer" };
  await recordExpense(db, "author", purchase);
  await recordExpense(db, "author", purchase);
  assert.equal(records.get("households/home/expenses/operation").paidBy, "payer");
  assert.ok(records.has("users/author/expenseSubmissions/operation"));
  assert.equal(records.has("users/payer/expenseSubmissions/operation"), false);
  await assert.rejects(recordExpense(db, "payer", purchase), { code: "already-exists" });
});

test("binds a queued receipt to its submitter before opening the transaction", async () => {
  const { db, records, payload } = fixture();
  const request = { ...payload, paidBy: "payer", submitterId: "author" };
  const noTransaction = {};
  await assert.rejects(recordExpense(noTransaction, "payer", request), { code: "aborted" });
  await assert.rejects(recordExpense(noTransaction, null, request), { code: "unauthenticated" });
  await assert.rejects(recordExpense(noTransaction, "author", { ...request, submitterId: null }),
    { code: "invalid-argument" });

  assert.equal(await recordExpense(db, "author", request), request);
  assert.equal(await recordExpense(db, "author", request), request);
  const saved = records.get("households/home/expenses/operation");
  assert.equal(saved.paidBy, "payer");
  assert.equal(Object.hasOwn(saved, "submitterId"), false);
  assert.ok(records.has("users/author/expenseSubmissions/operation"));
});

test("receipt-backed expenses match the priced included rows", async () => {
  const { db, records, payload } = fixture();
  const receipt = {
    ownerId: "author", householdId: "home",
    rows: [{ priceCents: 1000n }, { priceCents: 500n, includedInExpense: false }],
  };
  records.set("users/author/inventorySubmissions/operation", receipt);
  const fullPrice = { ...payload, totalAmountCents: "1500", shares: { author: "750", payer: "750" } };
  await assert.rejects(recordExpense(db, "author", fullPrice), { code: "failed-precondition" });
  receipt.rows[1].includedInExpense = "false";
  await assert.rejects(recordExpense(db, "author", fullPrice), { code: "failed-precondition" });
  receipt.rows[1].includedInExpense = false;
  receipt.rows[0].priceCents = null;
  await assert.rejects(recordExpense(db, "author", payload), { code: "failed-precondition" });
  receipt.rows[0].priceCents = 1000n;
  receipt.rows[0].includedInExpense = false;
  await assert.rejects(recordExpense(db, "author", payload), { code: "failed-precondition" });
  receipt.rows[0].includedInExpense = true;
  receipt.rows[1].priceCents = null;
  await recordExpense(db, "author", payload);
  assert.equal(records.get("households/home/expenses/operation").totalAmountCents, 1000n);
});

test("checks the subtotal of legacy receipt rows without cost-sharing flags", async () => {
  const { db, records, payload } = fixture();
  records.set("users/author/inventorySubmissions/operation", {
    ownerId: "author", householdId: "home", rows: [{ priceCents: 400n }, { priceCents: 600n }],
  });
  const wrongTotal = { ...payload, totalAmountCents: "1200", shares: { author: "600", payer: "600" } };
  await assert.rejects(recordExpense(db, "author", wrongTotal), { code: "failed-precondition" });
  assert.equal(records.has("households/home/expenses/operation"), false);
  assert.equal(await recordExpense(db, "author", payload), payload);
});

test("rejects malformed payloads and does not write on validation failure", async () => {
  const { db, records, payload } = fixture();
  const cases = [null, [], {}, { ...payload, extra: "forged" },
    ...["", " ", ".", "..", "a/b", "__reserved__", "x".repeat(1501)].map((id) => ({ ...payload, id })),
    ...[null, 1000, "0", "-1", "1.0", "01", "100000001", "9223372036854775807", "9223372036854775808"].map((totalAmountCents) =>
      ({ ...payload, totalAmountCents })),
    ...[null, [], {}, { author: "999" }, { author: "1001" }, { author: "-1" },
      { author: 1000 }, { "bad/id": "1000" }, { author: "9223372036854775808" }].map((shares) =>
      ({ ...payload, shares })),
  ];
  for (const request of cases) {
    await assert.rejects(recordExpense(db, "author", request), { code: "invalid-argument" });
  }
  assert.equal(records.size, 1);
  await assert.rejects(recordExpense(db, null, payload), { code: "unauthenticated" });
});

test("requires current membership on creation, replay and across households", async () => {
  const { db, records, payload } = fixture();
  await assert.rejects(recordExpense(db, "outsider", payload), { code: "permission-denied" });
  await assert.rejects(recordExpense(db, "author", { ...payload, paidBy: "outsider" }), { code: "permission-denied" });
  await assert.rejects(recordExpense(db, "author", { ...payload, shares: { outsider: "1000" } }), { code: "permission-denied" });
  await recordExpense(db, "author", payload);
  records.set("households/other", { type: "SHARED", memberIds: ["author", "payer"] });
  await assert.rejects(recordExpense(db, "author", { ...payload, householdId: "other" }), { code: "already-exists" });
  records.set("households/home", { type: "SHARED", memberIds: ["author"] });
  await recordExpense(db, "author", payload);
  await assert.rejects(recordExpense(db, "author", { ...payload, id: "new", shares: { payer: "1000" } }), { code: "permission-denied" });
  for (const parent of [undefined, { type: "PRIVATE", memberIds: ["author"] },
    { type: "SHARED", memberIds: "author" }, { type: "SHARED", memberIds: ["payer"] }]) {
    records.set("households/home", parent);
    await assert.rejects(recordExpense(db, "author", payload), { code: "permission-denied" });
  }
});

test("preserves the business cap and zero shares without floating point or prototype keys", async () => {
  const { db, records, payload } = fixture();
  const maximum = { ...payload, totalAmountCents: "100000000",
    shares: { author: "100000000", payer: "0" } };
  await recordExpense(db, "author", maximum);
  assert.equal(records.get("households/home/expenses/operation").totalAmountCents, 100000000n);
  const special = { ...payload, id: "special", paidBy: "constructor", totalAmountCents: "1",
    shares: JSON.parse('{"constructor":"1"}') };
  records.set("households/home", { type: "SHARED", memberIds: ["author", "constructor"] });
  await recordExpense(db, "constructor", special);
  assert.equal(Object.getOwnPropertyDescriptor(records.get("households/home/expenses/special").shares,
    "constructor").value, 1n);
});

test("propagates uncertain transaction failures without translating them to rejection", async () => {
  const { db, payload } = fixture();
  const error = new Error("Lost commit response");
  db.runTransaction = async () => { throw error; };
  await assert.rejects(recordExpense(db, "author", payload), (failure) => failure === error);
});

test("does not acknowledge orphaned or corrupted retry records", async () => {
  for (const corruption of ["missing-expense", "wrong-household", "extra-field", "wrong-share"]) {
    const { db, records, payload } = fixture();
    await recordExpense(db, "author", payload);
    if (corruption === "missing-expense") records.delete("households/home/expenses/operation");
    if (corruption === "wrong-household") records.set("users/author/expenseSubmissions/operation", { householdId: "other" });
    const saved = records.get("households/home/expenses/operation");
    if (corruption === "extra-field") saved.extra = "invalid";
    if (corruption === "wrong-share") records.set("households/home/expenses/operation", { ...saved, shares: { author: 1000n } });
    await assert.rejects(recordExpense(db, "author", payload), { code: "already-exists" });
  }
});

test("propagates a transaction read failure before writing", async () => {
  const { db, records, payload } = fixture();
  const error = new Error("Read failed");
  db.runTransaction = async (run) => run({ get: async () => { throw error; } });
  await assert.rejects(recordExpense(db, "author", payload), (failure) => failure === error);
  assert.equal(records.size, 1);
});

test("manual debt refuses a self-debt, a debtor naming others, a zero share and a third party", async () => {
  const { db, records, payload } = fixture();
  records.get("households/home").memberIds.push("third");
  const debt = { ...payload, id: "manual-debt-operation", paidBy: "payer", shares: { author: "1000" } };
  for (const [uid, request] of [
    ["author", { ...debt, paidBy: "author" }],
    ["author", { ...debt, shares: { author: "500", third: "500" } }],
    ["payer", { ...debt, shares: { author: "500", payer: "500" } }],
    ["payer", { ...debt, shares: { author: "1000", third: "0" } }],
    ["third", debt],
  ]) {
    await assert.rejects(recordManualDebt(db, uid, request), { code: "permission-denied" });
  }
  assert.equal(records.size, 1);
});

test("creditor records one debt owed by several members", async () => {
  const { db, records, payload } = fixture();
  records.get("households/home").memberIds.push("third");
  const debt = { ...payload, id: "manual-debt-group", paidBy: "payer",
    shares: { author: "501", third: "500" }, totalAmountCents: "1001", submitterId: "payer" };
  assert.equal(await recordManualDebt(db, "payer", debt), debt);
  assert.deepEqual(records.get("households/home/expenses/manual-debt-group").shares,
    { author: 501n, third: 500n });
});

test("manual debt is refused when the caller is not the account that queued it", async () => {
  const { db, records, payload } = fixture();
  const debt = { ...payload, id: "manual-debt-switch", paidBy: "payer", shares: { author: "1000" } };
  // Queued by the creditor, sent with the debtor's token after an account switch, and vice versa.
  for (const [uid, submitterId] of [["author", "payer"], ["payer", "author"], ["author", 7]]) {
    await assert.rejects(recordManualDebt(db, uid, { ...debt, submitterId }),
      { code: "permission-denied" });
  }
  // Older apps send no submitter and only ever queued the debtor's own debt.
  await assert.rejects(recordManualDebt(db, "payer", debt), { code: "permission-denied" });
  await assert.rejects(recordManualDebt(db, null, { ...debt, submitterId: "author" }),
    { code: "unauthenticated" });
  assert.equal(records.size, 1);
  const own = { ...debt, submitterId: "author" };
  assert.equal(await recordManualDebt(db, "author", own), own);
  assert.equal(Object.hasOwn(records.get("households/home/expenses/manual-debt-switch"), "submitterId"),
    false);
});

test("manual debt owed to the authenticated creditor is recorded once", async () => {
  const { db, records, payload } = fixture();
  const stored = { ...payload, id: "manual-debt-owed", paidBy: "payer", shares: { author: "1000" } };
  const debt = { ...stored, submitterId: "payer" };
  assert.equal(await recordManualDebt(db, "payer", debt), debt);
  const size = records.size;
  assert.equal(await recordManualDebt(db, "payer", debt), debt);
  assert.equal(records.size, size);
  assert.deepEqual(records.get("households/home/expenses/manual-debt-owed"), {
    ...stored, totalAmountCents: 1000n, shares: { author: 1000n },
  });
  assert.deepEqual(records.get("users/payer/expenseSubmissions/manual-debt-owed"), { householdId: "home" });
});

test("manual debt uses the authenticated debtor and preserves the ledger on replay", async () => {
  const { db, records, payload } = fixture();
  const debt = { ...payload, id: "manual-debt-operation", paidBy: "payer", shares: { author: "1000" } };
  await assert.rejects(recordExpense(db, "author", debt), { code: "invalid-argument" });
  assert.equal(records.size, 1);
  assert.equal(await recordManualDebt(db, "author", debt), debt);
  const size = records.size;
  assert.equal(await recordManualDebt(db, "author", debt), debt);
  assert.equal(records.size, size);
  assert.deepEqual(records.get("households/home/expenses/manual-debt-operation"), {
    ...debt, totalAmountCents: 1000n, shares: { author: 1000n },
  });
  assert.deepEqual(records.get("households/home/financeMetadata/settlementRevision"), {
    lastExpenseId: debt.id,
  });
  await assert.rejects(recordManualDebt(db, "author", { ...debt, totalAmountCents: "1001",
    shares: { author: "1001" } }), { code: "already-exists" });
});

test("receipt recovery preserves the original payer and never reapplies inventory", async () => {
  const { db, records, payload, creationTimes } = fixture();
  const request = { ...payload, paidBy: "payer", submitterId: "author" };
  const inventoryPath = "users/author/inventorySubmissions/operation";
  const expensePath = "households/home/expenses/operation";

  await assert.rejects(recoverLegacyReceiptExpense(db, "author", request), { code: "failed-precondition" });
  await assert.rejects(recoverLegacyReceiptExpense(db, "payer", request), { code: "aborted" });
  await assert.rejects(recoverLegacyReceiptExpense(db, "outsider", {
    ...request, submitterId: "outsider",
  }), { code: "permission-denied" });
  await assert.rejects(recoverLegacyReceiptExpense(db, "author", payload), { code: "invalid-argument" });
  await assert.rejects(recoverLegacyReceiptExpense(db, "author", {
    ...payload, submitterId: "author",
  }), { code: "invalid-argument" });
  assert.equal(records.has(expensePath), false);

  const inventory = {
    id: "operation", ownerId: "author", householdId: "home", rows: [{ priceCents: 1000n }],
  };
  records.set(inventoryPath, { ...inventory, householdId: "other" });
  await assert.rejects(recoverLegacyReceiptExpense(db, "author", request), { code: "failed-precondition" });
  assert.equal(records.has(expensePath), false);
  records.set(inventoryPath, inventory);
  await assert.rejects(recoverLegacyReceiptExpense(db, "author", request), { code: "aborted" });

  const configPath = "financeOperations/legacyReceiptRecovery";
  records.set(configPath, { inventoryCreatedBeforeMillis: 1000n });
  await assert.rejects(recoverLegacyReceiptExpense(db, "author", request), { code: "failed-precondition" });
  for (const creationTime of [1000, 1001]) {
    creationTimes.set(inventoryPath, creationTime);
    await assert.rejects(recoverLegacyReceiptExpense(db, "author", request), { code: "failed-precondition" });
    assert.equal(records.has(expensePath), false);
  }

  creationTimes.set(inventoryPath, 999);
  assert.equal(await recoverLegacyReceiptExpense(db, "author", request), request);
  assert.deepEqual(records.get(expensePath), {
    ...payload, paidBy: "payer", totalAmountCents: 1000n, shares: { author: 500n, payer: 500n },
  });
  assert.equal(records.get(inventoryPath), inventory);

  const updated = { ...records.get(expensePath), totalAmountCents: 600n, shares: { author: 600n } };
  records.set(expensePath, updated);
  records.delete(configPath);
  const before = structuredClone(records);
  await recoverLegacyReceiptExpense(db, "author", request);
  assert.deepEqual(records, before);
});
