// Co-authored-by: OpenAI Codex <noreply@openai.com>
const assert = require("node:assert/strict");
const { createHash, randomUUID } = require("node:crypto");
const { beforeEach, after, test } = require("node:test");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore } = require("firebase-admin/firestore");
const { reserveNormalizationAttempt } = require("./ingredient-normalization-budget");

const projectId = process.env.GCLOUD_PROJECT || "demo-sharemate";
assert.ok(projectId.startsWith("demo-") && process.env.FIRESTORE_EMULATOR_HOST &&
  process.env.FIREBASE_AUTH_EMULATOR_HOST, "Run with local Auth and Firestore emulators");

const app = initializeApp({ projectId }, `ingredient-budgets-${randomUUID()}`);
const db = getFirestore(app);
db.settings({ useBigInt: true });
const budgets = db.collection("ingredientNormalizationBudgets");
const project = budgets.doc("project");
const userRefs = new Map();
const accounts = [];
const DAY = "2026-12-06";
const START = Date.parse(`${DAY}T12:00:00Z`);
const SLOT = 30000;

function userRef(uid) {
  const id = createHash("sha256").update(uid).digest("hex");
  if (!userRefs.has(id)) userRefs.set(id, budgets.doc(id));
  return userRefs.get(id);
}

async function account() {
  const host = process.env.FIREBASE_AUTH_EMULATOR_HOST;
  const response = await fetch(`http://${host}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake-key`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ returnSecureToken: true }),
  });
  assert.ok(response.ok);
  const user = await response.json();
  accounts.push(user);
  return user;
}

beforeEach(() => project.delete());
after(async () => {
  await Promise.all([project, ...userRefs.values()].map(ref => ref.delete()));
  await Promise.all(accounts.map(user => getAuth(app).deleteUser(user.localId)));
  await deleteApp(app);
});

test("enforces two slots per UID and leaves project capacity available when one UID is refused", async () => {
  const uid = randomUUID();
  const other = randomUUID();
  assert.equal(await reserveNormalizationAttempt(db, uid, START), true);
  assert.equal(await reserveNormalizationAttempt(db, other, START + SLOT - 1), false);
  assert.equal((await userRef(other).get()).exists, false);
  assert.equal(await reserveNormalizationAttempt(db, uid, START + SLOT), true);
  assert.equal(await reserveNormalizationAttempt(db, uid, START + 2 * SLOT), false);
  assert.equal((await project.get()).data().count, 2n);
  assert.equal(await reserveNormalizationAttempt(db, other, START + 2 * SLOT), true);
  assert.equal((await userRef(uid).get()).data().count, 2n);
  assert.equal((await userRef(other).get()).data().count, 1n);
  assert.equal((await project.get()).data().count, 3n);
});

test("concurrent UIDs can commit only one last project slot and the losing counters stay absent", async () => {
  await project.set({ day: DAY, count: 14, lastAcceptedAt: START - SLOT });
  const uids = Array.from({ length: 4 }, () => randomUUID());
  const results = await Promise.all(uids.map(uid => reserveNormalizationAttempt(db, uid, START)));
  assert.equal(results.filter(Boolean).length, 1);
  assert.deepEqual((await project.get()).data(), { day: DAY, count: 15n, lastAcceptedAt: BigInt(START) });
  const snapshots = await db.getAll(...uids.map(userRef));
  assert.deepEqual(snapshots.map(snap => snap.data()?.count ?? 0n), results.map(ok => ok ? 1n : 0n));
  const later = randomUUID();
  assert.equal(await reserveNormalizationAttempt(db, later, START + SLOT), false);
  assert.equal((await userRef(later).get()).exists, false);
});

test("UTC rollover preserves the global cooldown across different UIDs and resets both daily counts", async () => {
  const last = Date.parse(`${DAY}T23:59:50Z`);
  const uid = randomUUID();
  const other = randomUUID();
  await userRef(uid).set({ day: DAY, count: 2, lastAcceptedAt: last });
  await project.set({ day: DAY, count: 15, lastAcceptedAt: last });
  assert.equal(await reserveNormalizationAttempt(db, other, last + 10000), false);
  assert.equal(await reserveNormalizationAttempt(db, uid, last + SLOT - 1), false);
  assert.equal(await reserveNormalizationAttempt(db, uid, last + SLOT), true);
  const reset = { day: "2026-12-07", count: 1n, lastAcceptedAt: BigInt(last + SLOT) };
  assert.deepEqual((await userRef(uid).get()).data(), reset);
  assert.deepEqual((await project.get()).data(), reset);
  assert.equal((await userRef(other).get()).exists, false);
});

test("Firestore rules reserve counter reads and writes for the backend", async () => {
  const [owner, other] = await Promise.all([account(), account()]);
  const user = userRef(owner.localId);
  const missing = userRef(other.localId);
  assert.equal(await reserveNormalizationAttempt(db, owner.localId, START), true);
  const root = `http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/projects/${projectId}` +
    "/databases/(default)/documents/ingredientNormalizationBudgets";
  const write = JSON.stringify({ fields: {
    day: { stringValue: DAY }, count: { integerValue: "2" },
    lastAcceptedAt: { integerValue: String(START) },
  } });
  const attempts = [["GET", root], ["POST", `${root}?documentId=${missing.id}`, write]];
  for (const ref of [user, project]) {
    const url = `${root}/${ref.id}`;
    attempts.push(["GET", url], ["PATCH", url, write], ["DELETE", url]);
  }
  for (const client of [owner, other, null]) {
    for (const [method, url, body] of attempts) {
      const headers = { "content-type": "application/json" };
      if (client) headers.authorization = `Bearer ${client.idToken}`;
      const response = await fetch(url, { method, headers, body });
      assert.equal(response.status, 403, `${method}: ${await response.text()}`);
    }
  }
  assert.equal((await user.get()).data().count, 1n);
  assert.equal((await project.get()).data().count, 1n);
  assert.equal((await missing.get()).exists, false);
});
