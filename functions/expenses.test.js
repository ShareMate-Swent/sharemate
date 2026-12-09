// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { before, after, test } = require("node:test");
const assert = require("node:assert/strict");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getFirestore, Timestamp } = require("firebase-admin/firestore");
const { HOUSEHOLDS, EXPENSES, SETTLEMENTS, CREATED_AT, VOIDED_AT, SHARED_FRIDGE_TYPE } =
  require("./finance-common");
const { functions: emulator } = require("../firebase.json").emulators;
const projectId = process.env.GCLOUD_PROJECT || "demo-sharemate";
if (!process.env.FIRESTORE_EMULATOR_HOST || !process.env.FIREBASE_AUTH_EMULATOR_HOST) {
  throw new Error("Run with the Auth, Firestore and Functions emulators.");
}
const app = initializeApp({ projectId }, "expense-tests");
const db = getFirestore(app);
db.settings({ useBigInt: true });
const householdId = "expense-tests";
const household = db.collection("households").doc(householdId);
const expenses = household.collection("expenses");
let author, payer, outsider;

const COMMIT_METHOD = "POST";
const JSON_MEDIA_TYPE = "application/json";
const SERVER_REQUEST_TIME = "REQUEST_TIME";
const HTTP_OK = 200;
const RECORD_MANUAL_DEBT = "recordManualDebt";
const RECORD_SETTLEMENT = "recordSettlement";
const DIRECT_PAYMENT_ID = "direct-payment";
async function recordDirectSettlement(payment, user) {
  const database = `projects/${projectId}/databases/(default)`;
  const document = db.collection(HOUSEHOLDS).doc(payment.householdId)
    .collection(SETTLEMENTS).doc(payment.id);
  const { amountCents, ...identifiers } = payment;
  const fields = Object.fromEntries(Object.entries(identifiers).map(([field, stringValue]) =>
    [field, { stringValue }]));
  const response = await fetch(
    `http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/${database}/documents:commit`,
    {
      method: COMMIT_METHOD,
      headers: { authorization: `Bearer ${user.idToken}`, "content-type": JSON_MEDIA_TYPE },
      body: JSON.stringify({ writes: [{
        update: {
          name: `${database}/documents/${document.path}`,
          fields: { ...fields, amountCents: { integerValue: amountCents } },
        },
        updateTransforms: [{ fieldPath: CREATED_AT, setToServerValue: SERVER_REQUEST_TIME }],
      }] }),
    },
  );
  assert.equal(response.status, HTTP_OK, await response.text());
}

async function account() {
  const response = await fetch(
    `http://${process.env.FIREBASE_AUTH_EMULATOR_HOST}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake-key`,
    { method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ returnSecureToken: true }) });
  assert.ok(response.ok);
  return response.json();
}

function purchase(id, changes = {}) {
  return { id, householdId, paidBy: author.localId, totalAmountCents: "1000",
    shares: { [author.localId]: "500", [payer.localId]: "500" }, ...changes };
}

async function call(data, user = author, name = "recordExpense") {
  const host = process.env.SETTLEMENT_FUNCTIONS_HOST || `${emulator.host}:${emulator.port}`;
  const response = await fetch(`http://${host}/${projectId}/europe-west6/${name}`, {
    method: "POST", headers: { "content-type": "application/json",
      ...(user && { authorization: `Bearer ${user.idToken}` }) },
    body: JSON.stringify({ data }),
  });
  return response.json();
}

async function direct(id, method, user, fields) {
  const path = `households/${householdId}/expenses/${id}`;
  return fetch(`http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/projects/${projectId}/databases/(default)/documents/${path}`, {
    method, headers: { authorization: `Bearer ${user.idToken}`, "content-type": "application/json" },
    body: fields && JSON.stringify({ fields }),
  });
}

before(async () => {
  [author, payer, outsider] = await Promise.all(Array.from({ length: 3 }, account));
  await household.set({ type: "SHARED", memberIds: [author.localId, payer.localId] });
});
after(() => deleteApp(app));

test("authorizes caller, payer and every participant using the selected household", async () => {
  await db.collection("households").doc("expense-other").set({
    type: "SHARED", memberIds: [author.localId, outsider.localId],
  });
  await db.collection("households").doc("expense-private").set({
    type: "PRIVATE", memberIds: [author.localId, payer.localId],
  });
  const attempts = [
    [purchase("denied"), null, "UNAUTHENTICATED"],
    [purchase("denied"), outsider, "PERMISSION_DENIED"],
    [purchase("denied", { paidBy: outsider.localId }), author, "PERMISSION_DENIED"],
    [purchase("denied", { shares: { [outsider.localId]: "1000" } }), author, "PERMISSION_DENIED"],
    [purchase("denied", { householdId: "expense-other", shares: { [payer.localId]: "1000" } }), author, "PERMISSION_DENIED"],
    [purchase("denied", { householdId: "expense-private" }), author, "PERMISSION_DENIED"],
    [purchase("denied", { householdId: "expense-missing" }), author, "PERMISSION_DENIED"],
    [purchase("denied", { ownerId: author.localId }), outsider, "INVALID_ARGUMENT"],
  ];
  for (const [payload, user, status] of attempts) {
    assert.equal((await call(payload, user)).error?.status, status);
  }
  assert.equal((await expenses.get()).size, 0);
});

test("rejects malformed money, IDs and allocations without creating any expense", async () => {
  const attempts = [null, [], {},
    ...["", " ", ".", "..", "a/b", "__reserved__", "x".repeat(1501)].map((id) => purchase(id)),
    ...[0, 1, null, "", "0", "-1", "1.5", "01", "100000001", "9223372036854775807", "9223372036854775808"].map((totalAmountCents) =>
      purchase("invalid", { totalAmountCents })),
    ...[null, [], {}, { [author.localId]: "999" }, { [author.localId]: "1001" },
      { [author.localId]: 1000 }, { [author.localId]: "-1" }, { "a/b": "1000" },
      { [author.localId]: "9223372036854775808" }].map((shares) => purchase("invalid", { shares })),
    purchase("invalid", { paidBy: "a/b" }), purchase("invalid", { householdId: "a/b" }),
  ];
  for (const payload of attempts) {
    assert.equal((await call(payload)).error?.status, "INVALID_ARGUMENT", JSON.stringify(payload));
  }
  assert.equal((await expenses.get()).size, 0);
});

test("concurrent identical retries commit exactly one expense and preserve the ledger schema", async () => {
  const payload = purchase("retry");
  const results = await Promise.all([call(payload), call(payload)]);
  results.forEach((response) => assert.deepEqual(response.result, payload));
  assert.deepEqual((await expenses.doc("retry").get()).data(), {
    ...payload, totalAmountCents: 1000n,
    shares: { [author.localId]: 500n, [payer.localId]: 500n },
  });
  assert.equal((await expenses.get()).size, 1);
  assert.equal((await household.collection("financeMetadata").doc("settlementRevision").get())
    .get("lastExpenseId"), "retry");
  const reordered = purchase("retry", { shares: { [payer.localId]: "500", [author.localId]: "500" } });
  assert.deepEqual((await call(reordered)).result, reordered);
  assert.equal((await call(payload, payer)).error?.status, "ALREADY_EXISTS");
  for (const changes of [
    { totalAmountCents: "1001", shares: { [author.localId]: "501", [payer.localId]: "500" } },
    { shares: { [author.localId]: "1000" } },
  ]) assert.equal((await call(purchase("retry", changes))).error?.status, "ALREADY_EXISTS");
});

test("binds the submitter operation to one household, even with valid membership in both", async () => {
  const other = db.collection("households").doc("expense-second");
  await other.set({ type: "SHARED", memberIds: [author.localId, payer.localId] });
  assert.equal((await call(purchase("retry", { householdId: other.id }))).error?.status, "ALREADY_EXISTS");
  assert.equal((await other.collection("expenses").get()).size, 0);
  const payload = purchase("second-operation", { householdId: other.id });
  assert.deepEqual((await call(payload)).result, payload);
});

test("a member may record a different current payer with idempotent retries", async () => {
  const payload = purchase("other-payer", { paidBy: payer.localId });
  assert.deepEqual((await call(payload)).result, payload);
  assert.deepEqual((await call(payload)).result, payload);
  assert.equal((await expenses.doc(payload.id).get()).get("paidBy"), payer.localId);
  assert.equal((await call(payload, payer)).error?.status, "ALREADY_EXISTS");
});

test("legacy recovery enforces the trusted inventory cutoff", async () => {
  const receipts = db.collection("users").doc(author.localId).collection("inventorySubmissions");
  const config = db.doc("financeOperations/legacyReceiptRecovery");
  const endpoint = "recoverLegacyReceiptExpenseV1";
  const payload = (id) => purchase(id, { paidBy: payer.localId, submitterId: author.localId });
  const marker = (id) => ({ id, ownerId: author.localId, householdId, rows: [{ priceCents: 1000n }] });
  const oldId = "recover-before-cutoff";
  const lateId = "recover-after-cutoff";
  const oldWrite = await receipts.doc(oldId).create(marker(oldId));
  assert.equal((await call(payload(oldId), author, endpoint)).error?.status, "ABORTED");

  const cutoff = oldWrite.writeTime.toMillis() + 1;
  await config.set({ inventoryCreatedBeforeMillis: cutoff });
  try {
    const lateWrite = await receipts.doc(lateId).create(marker(lateId));
    assert.ok(lateWrite.writeTime.toMillis() >= cutoff);
    const configUrl = `http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/projects/${projectId}/databases/(default)/documents/${config.path}`;
    const forgedCutoff = await fetch(configUrl, {
      method: "PATCH",
      headers: { authorization: `Bearer ${author.idToken}`, "content-type": "application/json" },
      body: JSON.stringify({ fields: { inventoryCreatedBeforeMillis: { integerValue: String(cutoff + 100000) } } }),
    });
    assert.equal(forgedCutoff.status, 403);
    assert.equal((await call(payload(lateId), author, endpoint)).error?.status, "FAILED_PRECONDITION");
    assert.equal((await expenses.doc(lateId).get()).exists, false);
    assert.deepEqual((await receipts.doc(lateId).get()).data(), marker(lateId));

    assert.deepEqual((await call(payload(oldId), author, endpoint)).result, payload(oldId));
    assert.equal((await expenses.doc(oldId).get()).get("paidBy"), payer.localId);
  } finally {
    await config.delete();
  }
});

test("preserves bounded exact cents, accepts zero shares and lets payer consume no share", async () => {
  for (const amount of ["1", "100000000"]) {
    const payload = purchase(`amount-${amount}`, {
      totalAmountCents: amount, shares: { [payer.localId]: amount, [author.localId]: "0" },
    });
    assert.deepEqual((await call(payload)).result, payload);
    assert.equal((await expenses.doc(payload.id).get()).get("totalAmountCents"), BigInt(amount));
  }
});

test("rules permit member reads and deny direct expense and operation marker tampering", async () => {
  assert.equal((await direct("retry", "GET", payer)).status, 200);
  assert.equal((await direct("retry", "GET", outsider)).status, 403);
  const fields = { totalAmountCents: { integerValue: "1" } };
  for (const [id, method] of [["forged", "PATCH"], ["retry", "PATCH"], ["retry", "DELETE"]]) {
    assert.equal((await direct(id, method, author, method === "PATCH" ? fields : undefined)).status, 403);
  }
  const marker = `users/${author.localId}/expenseSubmissions/retry`;
  const response = await fetch(`http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/projects/${projectId}/databases/(default)/documents/${marker}`, {
    method: "PATCH", headers: { authorization: `Bearer ${author.idToken}`, "content-type": "application/json" },
    body: JSON.stringify({ fields: { householdId: { stringValue: "forged" } } }),
  });
  assert.equal(response.status, 403);
  assert.equal((await expenses.doc("retry").get()).get("totalAmountCents"), 1000n);
});

test("retains historical shares but revokes caller access before checking replay", async () => {
  await household.update({ memberIds: [author.localId] });
  assert.deepEqual((await call(purchase("retry"))).result, purchase("retry"));
  assert.equal((await call(purchase("departed-participant"))).error?.status, "PERMISSION_DENIED");
  await household.update({ memberIds: [payer.localId] });
  assert.equal((await call(purchase("retry"))).error?.status, "PERMISSION_DENIED");
  assert.equal((await direct("retry", "GET", author)).status, 403);
  assert.equal((await expenses.doc("retry").get()).exists, true);
});

test("records a manual debt owed to the authenticated creditor", async () => {
  await household.update({ memberIds: [author.localId, payer.localId] });
  const stored = purchase("manual-debt-owed", {
    paidBy: payer.localId, shares: { [author.localId]: "1000" },
  });
  const debt = { ...stored, submitterId: payer.localId };
  const record = (data, user) => call(data, user, "recordManualDebt");
  assert.equal((await record(debt, outsider)).error?.status, "PERMISSION_DENIED");
  assert.equal((await record(debt, author)).error?.status, "PERMISSION_DENIED");
  assert.equal((await record(stored, payer)).error?.status, "PERMISSION_DENIED");
  assert.equal((await record({ ...debt, shares: { [payer.localId]: "1000" } }, payer)).error?.status,
    "PERMISSION_DENIED");
  assert.deepEqual((await record(debt, payer)).result, debt);
  assert.deepEqual((await expenses.doc(debt.id).get()).data(), {
    ...stored, totalAmountCents: 1000n, shares: { [author.localId]: 1000n },
  });
  const group = purchase("manual-debt-owed-group", {
    paidBy: payer.localId, shares: { [author.localId]: "500", [outsider.localId]: "500" },
    submitterId: payer.localId,
  });
  assert.equal((await record(group, payer)).error?.status, "PERMISSION_DENIED");
  await household.update({ memberIds: [author.localId, payer.localId, outsider.localId] });
  try {
    assert.deepEqual((await record(group, payer)).result, group);
  } finally {
    await household.update({ memberIds: [author.localId, payer.localId] });
  }
});

test("records one manual debt for the authenticated debtor, including concurrent replay", async () => {
  await household.update({ memberIds: [author.localId, payer.localId] });
  const debt = purchase("manual-debt-example", {
    paidBy: payer.localId, shares: { [author.localId]: "1000" },
  });
  const record = (data, user) => call(data, user, "recordManualDebt");
  assert.equal((await record(debt, null)).error?.status, "UNAUTHENTICATED");
  assert.equal((await record(debt, outsider)).error?.status, "PERMISSION_DENIED");
  assert.equal((await record({ ...debt, paidBy: author.localId }, author)).error?.status, "PERMISSION_DENIED");
  assert.equal((await record({ ...debt, paidBy: outsider.localId }, author)).error?.status, "PERMISSION_DENIED");
  assert.equal((await record({ ...debt, householdId: "expense-other" }, author)).error?.status, "PERMISSION_DENIED");
  assert.equal((await call(debt, author)).error?.status, "INVALID_ARGUMENT");
  assert.equal((await direct(debt.id, "PATCH", author, {})).status, 403);
  assert.equal((await expenses.doc(debt.id).get()).exists, false);
  const before = (await expenses.get()).size;
  for (const answer of await Promise.all([record(debt, author), record(debt, author)])) {
    assert.deepEqual(answer.result, debt, JSON.stringify(answer));
  }
  assert.equal((await expenses.get()).size, before + 1);
  assert.deepEqual((await expenses.doc(debt.id).get()).data(), {
    ...debt, totalAmountCents: 1000n, shares: { [author.localId]: 1000n },
  });
  assert.equal((await call({ id: debt.id, householdId }, author, "deleteReceipt")).error?.status, "INVALID_ARGUMENT");
  await household.update({ memberIds: [payer.localId] });
  try {
    assert.equal((await record(debt, author)).error?.status, "PERMISSION_DENIED");
  } finally {
    await household.update({ memberIds: [author.localId, payer.localId] });
  }
});

test("only the original current debtor can change a manual debt and retries never rewrite it", async () => {
  const home = db.collection("households").doc("manual-debt-edit-tests");
  await home.set({ type: "SHARED", memberIds: [author.localId, payer.localId, outsider.localId] });
  const original = purchase("manual-debt-edit", {
    householdId: home.id, paidBy: payer.localId, shares: { [author.localId]: "1000" },
  });
  const replacement = { ...original, paidBy: outsider.localId, totalAmountCents: "800",
    shares: { [author.localId]: "800" } };
  const request = { operationId: "manual-edit", original, replacement };
  const change = (data, user = author) => call(data, user, "changeManualDebt");
  const document = home.collection("expenses").doc(original.id);
  assert.deepEqual((await call(original, author, "recordManualDebt")).result, original);
  const querySubmissions = (user, owner = author) => fetch(
    `http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/projects/${projectId}/databases/(default)/documents/users/${owner.localId}:runQuery`, {
      method: "POST",
      headers: { ...(user && { authorization: `Bearer ${user.idToken}` }), "content-type": "application/json" },
      body: JSON.stringify({ structuredQuery: { from: [{ collectionId: "expenseSubmissions" }],
        where: { fieldFilter: { field: { fieldPath: "householdId" }, op: "EQUAL",
          value: { stringValue: home.id } } } } }),
    });
  const own = await querySubmissions(author);
  assert.equal(own.status, 200);
  assert.ok((await own.json())[0].document.name.endsWith(original.id));
  assert.equal((await querySubmissions(payer)).status, 403);
  assert.equal((await querySubmissions(null)).status, 403);
  assert.equal((await change(request, null)).error?.status, "UNAUTHENTICATED");
  assert.equal((await change(request, payer)).error?.status, "INVALID_ARGUMENT");
  const forged = { ...original, paidBy: author.localId, shares: { [payer.localId]: "1000" } };
  assert.equal((await change({ ...request, original: forged, replacement: null }, payer)).error?.status,
    "PERMISSION_DENIED");
  assert.equal((await change({ ...request, replacement: { ...replacement, paidBy: "not-a-member" } }))
    .error?.status, "PERMISSION_DENIED");
  assert.equal((await change({ ...request, original: { ...original, householdId } })).error?.status,
    "INVALID_ARGUMENT");
  assert.equal((await change({ ...request, original: { ...original, householdId }, replacement: null }))
    .error?.status, "PERMISSION_DENIED");

  const results = await Promise.all([change(request), change(request)]);
  assert.deepEqual(results.map((result) => result.result), Array(2).fill({ operationId: request.operationId }));
  assert.equal((await document.get()).get("totalAmountCents"), 800n);
  assert.equal((await document.get()).get("paidBy"), outsider.localId);
  assert.equal((await change({ ...request, replacement: null })).error?.status, "ALREADY_EXISTS");
  assert.equal((await change({ ...request, operationId: "stale" })).error?.status, "FAILED_PRECONDITION");
  const deletion = { operationId: "manual-delete", original: replacement, replacement: null };
  assert.deepEqual((await change(deletion)).result, { operationId: deletion.operationId });
  assert.deepEqual((await change(request)).result, { operationId: request.operationId });
  assert.deepEqual((await change(deletion)).result, { operationId: deletion.operationId });
  assert.equal((await document.get()).exists, false);
  assert.equal((await call(original, author, "recordManualDebt")).error?.status, "ALREADY_EXISTS");
  await home.update({ memberIds: [payer.localId, outsider.localId] });
  assert.equal((await querySubmissions(author)).status, 403);
  assert.deepEqual((await change(deletion)).result, { operationId: deletion.operationId });
  assert.equal((await change({ ...deletion, operationId: "new-after-leaving" })).error?.status,
    "PERMISSION_DENIED");
});

test("the creditor who recorded an owed-to-me debt can change it until a later payment", async () => {
  const home = db.collection("households").doc("manual-debt-creditor-edit-tests");
  await home.set({ type: "SHARED", memberIds: [author.localId, payer.localId, outsider.localId] });
  const original = purchase("manual-debt-owed-to-me-edit", {
    householdId: home.id, paidBy: author.localId, totalAmountCents: "5000",
    shares: { [payer.localId]: "5000" },
  });
  const recorded = await call({ ...original, submitterId: author.localId }, author, "recordManualDebt");
  assert.equal(recorded.error, undefined);
  const replacement = { ...original, totalAmountCents: "501",
    shares: { [payer.localId]: "251", [outsider.localId]: "250" } };
  const change = (data, user = author) => call(data, user, "changeManualDebt");
  const request = { operationId: "creditor-edit", original, replacement };
  const document = home.collection("expenses").doc(original.id);

  // The debtor did not record it, and the creditor cannot turn it into a debt they owe.
  assert.equal((await change({ ...request, operationId: "debtor-delete", replacement: null }, payer))
    .error?.status, "PERMISSION_DENIED");
  const flipped = { ...original, paidBy: payer.localId, shares: { [author.localId]: "5000" } };
  assert.equal((await change({ ...request, replacement: flipped })).error?.status, "INVALID_ARGUMENT");
  const stranger = { ...replacement, shares: { "not-a-member": "501" } };
  assert.equal((await change({ ...request, replacement: stranger })).error?.status, "PERMISSION_DENIED");

  assert.deepEqual((await change(request)).result, { operationId: request.operationId });
  assert.equal((await document.get()).get("totalAmountCents"), 501n);
  assert.deepEqual(Object.keys((await document.get()).get("shares")).sort(),
    [outsider.localId, payer.localId].sort());

  const payment = { id: "creditor-edit-payment", householdId: home.id, payerId: payer.localId,
    recipientId: author.localId, amountCents: "251" };
  assert.deepEqual((await call(payment, payer, "recordSettlement")).result, payment);
  const deletion = { operationId: "creditor-delete", original: replacement, replacement: null };
  assert.equal((await change(deletion)).error?.status, "FAILED_PRECONDITION");
  assert.equal((await document.get()).exists, true);
});

test("a deleted manual debt ID stays reserved and an old marker never authorizes a new entry", async () => {
  const home = db.collection("households").doc("manual-debt-reuse-tests");
  await home.set({ type: "SHARED", memberIds: [author.localId, payer.localId, outsider.localId] });
  const original = purchase("manual-debt-reused", {
    householdId: home.id, paidBy: payer.localId, shares: { [author.localId]: "1000" },
  });
  const change = (data, user = author) => call(data, user, "changeManualDebt");
  const document = home.collection("expenses").doc(original.id);
  const tombstone = home.collection("manualDebtDeletions").doc(original.id);
  assert.deepEqual((await call(original, author, "recordManualDebt")).result, original);
  const stored = (await document.get()).data();
  const deletion = { operationId: "reuse-delete", original, replacement: null };
  assert.deepEqual((await change(deletion)).result, { operationId: deletion.operationId });
  assert.equal((await tombstone.get()).get("deletedBy"), author.localId);

  // No member can record a new debt under the deleted ID, even one without a marker for it.
  const reused = { ...original, paidBy: outsider.localId, shares: { [payer.localId]: "1000" } };
  assert.equal((await call(reused, payer, "recordManualDebt")).error?.status, "ALREADY_EXISTS");
  assert.equal((await document.get()).exists, false);

  // An ID deleted before tombstones existed can hold a newer entry; the old marker must not match it.
  await tombstone.delete();
  await document.set(stored);
  assert.equal((await change({ ...deletion, operationId: "stale-marker" })).error?.status,
    "PERMISSION_DENIED");
  assert.equal((await document.get()).exists, true);
});

test("manual debts can change after older payments and freeze after later payments", async () => {
  const home = db.collection("households").doc("manual-debt-payment-tests");
  await home.set({ type: "SHARED", memberIds: [author.localId, payer.localId] });
  const create = (id) => purchase(id, {
    householdId: home.id, paidBy: payer.localId, shares: { [author.localId]: "1000" },
  });
  const first = create("manual-debt-before-payment");
  const later = create("manual-debt-after-payment");
  const payment = { id: "payment", householdId: home.id, payerId: author.localId,
    recipientId: payer.localId, amountCents: "1000" };
  assert.deepEqual((await call(first, author, "recordManualDebt")).result, first);
  assert.deepEqual((await call(payment, author, "recordSettlement")).result, payment);
  assert.deepEqual((await call(later, author, "recordManualDebt")).result, later);
  const remove = (original) => call({ operationId: original.id, original, replacement: null },
    author, "changeManualDebt");
  assert.equal((await remove(first)).error?.status, "FAILED_PRECONDITION");
  const latest = home.collection("financeMetadata").doc("latestSettlement");
  assert.ok((await latest.get()).get("recordedAt"));
  await latest.delete(); // Simulate a payment from before the timestamp was tracked.
  assert.equal((await remove(first)).error?.status, "FAILED_PRECONDITION");
  assert.ok((await latest.get()).get("recordedAt"));
  assert.deepEqual((await remove(later)).result, { operationId: later.id });
  assert.equal((await home.collection("expenses").get()).size, 1);
  assert.equal((await home.collection("settlements").get()).size, 1);

  const afterLegacyPayment = create("manual-debt-after-legacy-payment");
  assert.deepEqual((await call(afterLegacyPayment, author, RECORD_MANUAL_DEBT)).result, afterLegacyPayment);
  await recordDirectSettlement({ ...payment, id: DIRECT_PAYMENT_ID }, author);
  assert.equal((await remove(afterLegacyPayment)).error?.status, "FAILED_PRECONDITION");
  assert.ok((await home.collection(EXPENSES).doc(afterLegacyPayment.id).get()).exists);
});

test("an older client settles the remaining debt after a direct payment", async () => {
  const home = db.collection(HOUSEHOLDS).doc("mixed-settlement-history");
  await home.set({ type: SHARED_FRIDGE_TYPE, memberIds: [author.localId, payer.localId] });
  const debt = purchase("manual-debt-mixed-history", {
    householdId: home.id, paidBy: payer.localId, shares: { [author.localId]: "1000" },
  });
  assert.deepEqual((await call(debt, author, RECORD_MANUAL_DEBT)).result, debt);
  const payment = (id, amountCents) => ({ id, householdId: home.id, payerId: author.localId,
    recipientId: payer.localId, amountCents });
  const pay = (request) => call(request, author, RECORD_SETTLEMENT);
  const legacyPayment = payment("legacy-payment", "100");
  assert.deepEqual((await pay(legacyPayment)).result, legacyPayment);

  const direct = payment(DIRECT_PAYMENT_ID, "400");
  await recordDirectSettlement(direct, author);
  const history = home.collection(SETTLEMENTS);
  assert.ok((await history.doc(direct.id).get()).get(CREATED_AT) instanceof Timestamp);
  const voided = payment("voided-payment", "200");
  await recordDirectSettlement(voided, author);
  await history.doc(voided.id).update({ [VOIDED_AT]: Timestamp.now() });

  const overpayment = payment("overpayment", "501");
  assert.equal((await pay(overpayment)).error?.message, "The settlement exceeds the outstanding debt.");
  assert.equal((await history.doc(overpayment.id).get()).exists, false);
  const remainder = payment("remaining-debt", "500");
  assert.deepEqual((await pay(remainder)).result, remainder);
  assert.deepEqual((await pay(remainder)).result, remainder);
  assert.equal((await history.get()).size, 4);

  await history.doc(direct.id).update({ [CREATED_AT]: "invalid" });
  assert.equal((await pay(payment("invalid-history", "1"))).error?.message, "Invalid household ledger.");
});

test("a switched account in the same household cannot send the original account's receipt", async () => {
  const payload = purchase("account-switch", { paidBy: payer.localId });
  const queued = { ...payload, submitterId: author.localId };
  const id = payload.id;
  const submission = (user) => db.doc(`users/${user.localId}/expenseSubmissions/${id}`);
  assert.equal((await call(queued, payer)).error?.status, "ABORTED");
  assert.equal((await expenses.doc(id).get()).exists, false);
  assert.equal((await submission(payer).get()).exists, false);

  assert.deepEqual((await call(queued, author)).result, queued);
  assert.deepEqual((await call(queued, author)).result, queued);
  assert.equal((await submission(author).get()).exists, true);
  assert.deepEqual((await expenses.doc(id).get()).data(), {
    ...payload, totalAmountCents: 1000n,
    shares: { [author.localId]: 500n, [payer.localId]: 500n },
  });
});
