// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { after, before, test } = require("node:test");
const assert = require("node:assert/strict");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");
const { HOUSEHOLDS, SETTLEMENTS } = require("./finance-common");

const projectId = process.env.GCLOUD_PROJECT || "demo-sharemate";
const householdId = "settlement-tests";
const LEGACY_PAYMENT_ID = "legacy-payment";
const LEGACY_AMOUNT_CENTS = 600;
const DOCUMENT_READ = "GET";
const DOCUMENT_PATCH = "PATCH";
const DOCUMENT_DELETE = "DELETE";
const HTTP_OK = 200;
const ACCESS_DENIED = 403;
const FORGED_PAYMENT_ID = "forged";
const AMOUNT_CENTS = "amountCents";
const emulatorReady = process.env.FIRESTORE_EMULATOR_HOST && process.env.FIREBASE_AUTH_EMULATOR_HOST;
if (!emulatorReady) throw new Error("Run with the Auth, Firestore and Functions emulators.");

const app = initializeApp({ projectId });
const db = getFirestore(app);
const household = db.collection("households").doc(householdId);
const settlements = household.collection("settlements");
let payer, recipient, outsider, otherMember;

async function account() {
  const host = process.env.FIREBASE_AUTH_EMULATOR_HOST;
  const response = await fetch(
    `http://${host}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake-key`,
    { method: "POST", headers: { "content-type": "application/json" },
      body: JSON.stringify({ returnSecureToken: true }) },
  );
  assert.ok(response.ok, await response.clone().text());
  return response.json();
}

function settlementDocument(id, method, user, fields, targetHousehold = householdId) {
  const host = process.env.FIRESTORE_EMULATOR_HOST;
  const path = db.collection(HOUSEHOLDS).doc(targetHousehold).collection(SETTLEMENTS).doc(id).path;
  return fetch(`http://${host}/v1/projects/${projectId}/databases/(default)/documents/${path}`,
    { method, headers: { authorization: `Bearer ${user.idToken}`,
      "content-type": "application/json" }, body: fields && JSON.stringify({ fields }) });
}

before(async () => {
  [payer, recipient, outsider, otherMember] = await Promise.all(
    Array.from({ length: 4 }, account),
  );
  await household.set({
    type: "SHARED", memberIds: [payer.localId, recipient.localId, otherMember.localId],
  });
  await settlements.doc(LEGACY_PAYMENT_ID).create({
    id: LEGACY_PAYMENT_ID, householdId, payerId: payer.localId, recipientId: recipient.localId,
    amountCents: LEGACY_AMOUNT_CENTS,
  });
});

after(() => deleteApp(app));

test("rules allow member reads and deny malformed writes and deletion of a legacy payment", async () => {
  assert.equal((await settlementDocument(LEGACY_PAYMENT_ID, DOCUMENT_READ, recipient)).status, HTTP_OK);
  assert.equal((await settlementDocument(LEGACY_PAYMENT_ID, DOCUMENT_READ, outsider)).status, ACCESS_DENIED);
  const fields = { amountCents: { integerValue: "1" } };
  assert.equal((await settlementDocument(FORGED_PAYMENT_ID, DOCUMENT_PATCH, payer, fields)).status, ACCESS_DENIED);
  assert.equal((await settlementDocument(LEGACY_PAYMENT_ID, DOCUMENT_PATCH, payer, fields)).status, ACCESS_DENIED);
  assert.equal((await settlementDocument(LEGACY_PAYMENT_ID, DOCUMENT_DELETE, payer)).status, ACCESS_DENIED);
  assert.equal((await settlements.doc(LEGACY_PAYMENT_ID).get()).get(AMOUNT_CENTS), LEGACY_AMOUNT_CENTS);
});

test("revoked members cannot read a previously committed payment", async () => {
  await household.update({ memberIds: [recipient.localId, otherMember.localId] });
  assert.equal((await settlementDocument(LEGACY_PAYMENT_ID, DOCUMENT_READ, payer)).status, ACCESS_DENIED);
  assert.equal((await settlements.get()).size, 1);
});

test("knowing the household ID cannot forge membership and gain settlement access", async () => {
  const id = "protected-household";
  await db.collection("households").doc(id).set({
    type: "SHARED", memberIds: [recipient.localId], inviteCode: "ACTUAL",
  });
  const protectedHome = db.collection(HOUSEHOLDS).doc(id);
  await protectedHome.collection(SETTLEMENTS).doc(LEGACY_PAYMENT_ID).create({
    id: LEGACY_PAYMENT_ID, householdId: id, payerId: recipient.localId,
    recipientId: otherMember.localId, amountCents: LEGACY_AMOUNT_CENTS,
  });
  const database = `projects/${projectId}/databases/(default)`;
  const endpoint = `http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/${database}/documents:commit`;
  const join = (code) => fetch(endpoint, {
    method: "POST",
    headers: { authorization: `Bearer ${outsider.idToken}`, "content-type": "application/json" },
    body: JSON.stringify({ writes: [
      { transform: {
        document: `${database}/documents/households/${id}`,
        fieldTransforms: [{ fieldPath: "memberIds",
          appendMissingElements: { values: [{ stringValue: outsider.localId }] } }],
      } },
      { update: { name: `${database}/documents/users/${outsider.localId}`, fields: {
        householdId: { stringValue: id }, joinCode: { stringValue: code },
      } } },
    ] }),
  });

  assert.equal((await join("GUESSED")).status, 403);
  const read = () => settlementDocument(LEGACY_PAYMENT_ID, DOCUMENT_READ, outsider, undefined, id);
  assert.equal((await read()).status, ACCESS_DENIED);
  assert.equal((await join("ACTUAL")).status, 200);
  assert.equal((await read()).status, HTTP_OK);
});
