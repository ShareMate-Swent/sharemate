const { after, before, test } = require('node:test');
const assert = require('node:assert/strict');
const { randomUUID } = require('node:crypto');
const { initializeApp, deleteApp } = require('firebase-admin/app');
const { getFirestore } = require('firebase-admin/firestore');

const project = process.env.GCLOUD_PROJECT || 'demo-sharemate';
const auth = process.env.FIREBASE_AUTH_EMULATOR_HOST;
const firestore = process.env.FIRESTORE_EMULATOR_HOST;
if (!auth || !firestore) throw new Error('Run against the Auth and Firestore emulators.');
const app = initializeApp({ projectId: project }, 'direct-receipt-rules');
const db = getFirestore(app);
const database = `projects/${project}/databases/(default)`;
const home = randomUUID();
let owner, member;

async function account() {
  const response = await fetch(`http://${auth}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({ returnSecureToken: true }),
  });
  assert.equal(response.status, 200);
  return response.json();
}
const marker = (id, user = owner) => `users/${user.localId}/expenseSubmissions/${id}`;
const expense = id => `households/${home}/expenses/${id}`;
const str = stringValue => ({ stringValue });
const update = (path, fields) => ({ update: { name: `${database}/documents/${path}`, fields } });
const markerWrite = (id, user = owner) => update(marker(id, user), { householdId: str(home) });
const expenseWrite = (id, payer = owner, author = payer) => ({
  ...update(expense(id), {
    id: str(id), householdId: str(home), paidBy: str(payer.localId),
    authorId: str(author.localId),
    totalAmountCents: { integerValue: '100' },
    participants: { arrayValue: { values: [str(member.localId)] } },
  }),
  updateTransforms: [{ fieldPath: 'createdAt', setToServerValue: 'REQUEST_TIME' }],
});
const commit = (user, writes) => fetch(`http://${firestore}/v1/${database}/documents:commit`, {
  method: 'POST',
  headers: { authorization: `Bearer ${user.idToken}`, 'content-type': 'application/json' },
  body: JSON.stringify({ writes }),
});
async function inventory(id, householdId = home) {
  await db.doc(`users/${owner.localId}/inventorySubmissions/${id}`).set({
    id, ownerId: owner.localId, householdId, rows: [{ id: 'milk' }],
  });
}

before(async () => {
  [owner, member] = await Promise.all([account(), account()]);
  await db.doc(`households/${home}`).set({ type: 'SHARED', memberIds: [owner.localId, member.localId] });
});
after(async () => {
  await db.recursiveDelete(db.doc(`households/${home}`));
  await deleteApp(app);
});

test('receipt owner creates a ledger record and matching marker in one batch', async () => {
  const id = randomUUID();
  await inventory(id);
  const accepted = await commit(owner, [expenseWrite(id), markerWrite(id)]);
  assert.equal(accepted.status, 200, await accepted.text());
  assert.equal((await db.doc(marker(id)).get()).get('householdId'), home);
  assert.equal((await db.doc(expense(id)).get()).get('authorId'), owner.localId);
  const replay = await commit(owner, [expenseWrite(id), markerWrite(id)]);
  assert.equal(replay.status, 403, await replay.text());
});

test('a marker cannot be forged or attached to an existing expense', async () => {
  const id = randomUUID();
  await inventory(id);
  const unmatched = await commit(owner, [markerWrite(id)]);
  assert.equal(unmatched.status, 403, await unmatched.text());
  const foreign = await commit(member, [expenseWrite(id, member), markerWrite(id, owner)]);
  assert.equal(foreign.status, 403, await foreign.text());
  assert.equal((await db.doc(expense(id)).get()).exists, false);
  const standalone = await commit(owner, [expenseWrite(id)]);
  assert.equal(standalone.status, 200, await standalone.text());
  const attachment = await commit(owner, [markerWrite(id)]);
  assert.equal(attachment.status, 403, await attachment.text());
});

test('a receipt batch cannot name another member as the expense author', async () => {
  const id = randomUUID();
  await inventory(id);
  const response = await commit(owner, [expenseWrite(id, owner, member), markerWrite(id)]);
  assert.equal(response.status, 403, await response.text());
  assert.equal((await db.doc(expense(id)).get()).exists, false);
  assert.equal((await db.doc(marker(id)).get()).exists, false);
});

test('wrong-household inventory fails the whole batch', async () => {
  const id = randomUUID();
  await inventory(id, randomUUID());
  const response = await commit(owner, [expenseWrite(id), markerWrite(id)]);
  assert.equal(response.status, 403, await response.text());
  assert.equal((await db.doc(expense(id)).get()).exists, false);
  assert.equal((await db.doc(marker(id)).get()).exists, false);
});
