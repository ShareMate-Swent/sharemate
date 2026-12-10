// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { before, after, test } = require("node:test");
const assert = require("node:assert/strict");
const { execFile } = require("node:child_process");
const path = require("node:path");
const { promisify } = require("node:util");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getFirestore, FieldValue } = require("firebase-admin/firestore");
const { MANUAL_DEBT_CALLABLES } = require("./scripts/verify-manual-debt");
const {
  HOUSEHOLDS, EXPENSES, SETTLEMENTS, FINANCE_METADATA, LATEST_SETTLEMENT, RECORDED_AT, CREATED_AT,
  SHARED_FRIDGE_TYPE, USERS, EXPENSE_SUBMISSIONS,
} = require("./finance-common");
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
const LEGACY_PAYMENT_ID = "legacy-payment";
const DIRECT_PAYMENT_ID = "direct-payment";
const DEBT_AFTER_LEGACY_PAYMENT_ID = "manual-debt-after-legacy-payment";
const RECOVERED_RECEIPT_ID = "recover-before-cutoff";
const OTHER_HOUSEHOLD_ID = "expense-other";
const READ_DOCUMENT = "GET";
const PATCH_DOCUMENT = "PATCH";
const DELETE_DOCUMENT = "DELETE";
const FORGED_RECEIPT_ID = "forged";
const TOTAL_AMOUNT_CENTS = "totalAmountCents";
const LEGACY_RECEIPT_ID = "legacy-receipt";
const LEGACY_RECEIPT_TOTAL = 1000n;
const FINANCE_REGION = "europe-west6";
const RECORD_MANUAL_DEBT = "recordManualDebt";
const VERIFY_MANUAL_DEBT_SCRIPT = path.join(__dirname, "scripts", "verify-manual-debt.js");
const RECOVER_LEGACY_RECEIPT = "recoverLegacyReceiptExpenseV1";
const ACCESS_DENIED = 403;
const RETRY_REQUIRED = "ABORTED";
const MEMBERSHIP_REFUSAL = "PERMISSION_DENIED";
const FAILED_PRECONDITION = "FAILED_PRECONDITION";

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

function functionsBaseUrl() {
  const host = process.env.SETTLEMENT_FUNCTIONS_HOST || `${emulator.host}:${emulator.port}`;
  return `http://${host}/${projectId}/${FINANCE_REGION}`;
}

async function call(data, user, name) {
  const response = await fetch(`${functionsBaseUrl()}/${name}`, {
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
  await db.collection(HOUSEHOLDS).doc(OTHER_HOUSEHOLD_ID).set({
    type: SHARED_FRIDGE_TYPE, memberIds: [author.localId, outsider.localId],
  });
});
after(() => deleteApp(app));

test("deployment check verifies both manual debt endpoints without a user", async () => {
  const { stdout, stderr } = await promisify(execFile)(process.execPath,
    [VERIFY_MANUAL_DEBT_SCRIPT, functionsBaseUrl()]);
  assert.equal(stderr, "");
  assert.deepEqual(stdout.trim().split(/\r?\n/), MANUAL_DEBT_CALLABLES.map(
    (callable) => `${callable} is reachable and requires authentication.`));
});

test("legacy recovery enforces the trusted inventory cutoff", async () => {
  const receipts = db.collection("users").doc(author.localId).collection("inventorySubmissions");
  const config = db.doc("financeOperations/legacyReceiptRecovery");
  const payload = (id) => purchase(id, { paidBy: payer.localId, submitterId: author.localId });
  const marker = (id) => ({ id, ownerId: author.localId, householdId, rows: [{ priceCents: 1000n }] });
  const oldId = RECOVERED_RECEIPT_ID;
  const lateId = "recover-after-cutoff";
  const oldWrite = await receipts.doc(oldId).create(marker(oldId));
  assert.equal((await call(payload(oldId), author, RECOVER_LEGACY_RECEIPT)).error?.status, RETRY_REQUIRED);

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
    assert.equal((await call(payload(lateId), author, RECOVER_LEGACY_RECEIPT)).error?.status, FAILED_PRECONDITION);
    assert.equal((await expenses.doc(lateId).get()).exists, false);
    assert.deepEqual((await receipts.doc(lateId).get()).data(), marker(lateId));

    const queued = payload(oldId);
    assert.equal((await call(queued, payer, RECOVER_LEGACY_RECEIPT)).error?.status,
      RETRY_REQUIRED);
    assert.equal((await expenses.doc(oldId).get()).exists, false);
    assert.deepEqual((await call(queued, author, RECOVER_LEGACY_RECEIPT)).result, queued);

    await household.update({ memberIds: [author.localId] });
    assert.deepEqual((await call(queued, author, RECOVER_LEGACY_RECEIPT)).result, queued);
    await household.update({ memberIds: [payer.localId] });
    assert.equal((await call(queued, author, RECOVER_LEGACY_RECEIPT)).error?.status, MEMBERSHIP_REFUSAL);
    assert.equal((await direct(oldId, READ_DOCUMENT, author)).status, ACCESS_DENIED);
    assert.equal((await expenses.doc(oldId).get()).get("paidBy"), payer.localId);
  } finally {
    await household.update({ memberIds: [author.localId, payer.localId] });
    await config.delete();
  }
});

test("rules permit member reads and deny direct expense and operation marker tampering", async () => {
  const original = purchase(LEGACY_RECEIPT_ID);
  const shares = Object.fromEntries(Object.entries(original.shares).map(([id, value]) => [id, BigInt(value)]));
  await expenses.doc(LEGACY_RECEIPT_ID).create({ ...original, totalAmountCents: LEGACY_RECEIPT_TOTAL, shares });
  const marker = db.collection(USERS).doc(author.localId)
    .collection(EXPENSE_SUBMISSIONS).doc(LEGACY_RECEIPT_ID);
  await marker.create({ householdId });
  assert.equal((await direct(LEGACY_RECEIPT_ID, READ_DOCUMENT, payer)).status, HTTP_OK);
  assert.equal((await direct(LEGACY_RECEIPT_ID, READ_DOCUMENT, outsider)).status, ACCESS_DENIED);
  const fields = { totalAmountCents: { integerValue: "1" } };
  for (const id of [FORGED_RECEIPT_ID, LEGACY_RECEIPT_ID]) {
    assert.equal((await direct(id, PATCH_DOCUMENT, author, fields)).status, ACCESS_DENIED);
  }
  assert.equal((await direct(LEGACY_RECEIPT_ID, DELETE_DOCUMENT, author)).status, ACCESS_DENIED);
  const response = await fetch(`http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/projects/${projectId}/databases/(default)/documents/${marker.path}`, {
    method: "PATCH", headers: { authorization: `Bearer ${author.idToken}`, "content-type": "application/json" },
    body: JSON.stringify({ fields: { householdId: { stringValue: "forged" } } }),
  });
  assert.equal(response.status, 403);
  assert.equal((await expenses.doc(LEGACY_RECEIPT_ID).get()).get(TOTAL_AMOUNT_CENTS), LEGACY_RECEIPT_TOTAL);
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
  assert.equal((await record({ ...debt, householdId: OTHER_HOUSEHOLD_ID }, author)).error?.status, MEMBERSHIP_REFUSAL);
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

test("two members recording different manual debts at once both keep their debt", async () => {
  await household.update({ memberIds: [author.localId, payer.localId] });
  const owedByAuthor = purchase("manual-debt-both-author", {
    paidBy: payer.localId, totalAmountCents: "700", shares: { [author.localId]: "700" },
  });
  const owedByPayer = purchase("manual-debt-both-payer", {
    paidBy: author.localId, totalAmountCents: "300", shares: { [payer.localId]: "300" },
  });
  const record = (data, user) => call(data, user, "recordManualDebt");
  const [first, second] = await Promise.all([
    record(owedByAuthor, author), record(owedByPayer, payer),
  ]);
  assert.deepEqual(first.result, owedByAuthor, JSON.stringify(first));
  assert.deepEqual(second.result, owedByPayer, JSON.stringify(second));
  for (const debt of [owedByAuthor, owedByPayer]) {
    const stored = (await expenses.doc(debt.id).get()).data();
    assert.equal(stored.paidBy, debt.paidBy);
    assert.deepEqual(Object.keys(stored.shares), Object.keys(debt.shares));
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
  await recordDirectSettlement(payment, payer);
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
  const legacyPayment = { ...payment, id: LEGACY_PAYMENT_ID, amountCents: BigInt(payment.amountCents) };
  await home.collection(SETTLEMENTS).doc(legacyPayment.id).create(legacyPayment);
  const latest = home.collection(FINANCE_METADATA).doc(LATEST_SETTLEMENT);
  await latest.set({ [RECORDED_AT]: FieldValue.serverTimestamp() });
  assert.deepEqual((await call(later, author, "recordManualDebt")).result, later);
  const remove = (original) => call({ operationId: original.id, original, replacement: null },
    author, "changeManualDebt");
  assert.equal((await remove(first)).error?.status, "FAILED_PRECONDITION");
  assert.ok((await latest.get()).get("recordedAt"));
  await latest.delete(); // Simulate a payment from before the timestamp was tracked.
  assert.equal((await remove(first)).error?.status, "FAILED_PRECONDITION");
  assert.ok((await latest.get()).get("recordedAt"));
  assert.deepEqual((await remove(later)).result, { operationId: later.id });
  assert.equal((await home.collection("expenses").get()).size, 1);
  assert.equal((await home.collection("settlements").get()).size, 1);

  // A direct payment must lock a debt even when the legacy marker has already been backfilled.
  const afterLegacyPayment = create(DEBT_AFTER_LEGACY_PAYMENT_ID);
  assert.deepEqual((await call(afterLegacyPayment, author, RECORD_MANUAL_DEBT)).result, afterLegacyPayment);
  await recordDirectSettlement({ ...payment, id: DIRECT_PAYMENT_ID }, author);
  assert.equal((await remove(afterLegacyPayment)).error?.status, FAILED_PRECONDITION);
  assert.ok((await home.collection(EXPENSES).doc(afterLegacyPayment.id).get()).exists);
});
