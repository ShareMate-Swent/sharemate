// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { before, after, test } = require("node:test");
const assert = require("node:assert/strict");
const { randomUUID } = require("node:crypto");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getAuth } = require("firebase-admin/auth");
const { getFirestore, Timestamp } = require("firebase-admin/firestore");
const { suggestRecipes } = require("./recipes");
const { recipeBudgetDocument } = require("./recipe-rate-limit");
const projectId = process.env.GCLOUD_PROJECT || "demo-sharemate";
assert.ok(projectId.startsWith("demo-") && process.env.FIRESTORE_EMULATOR_HOST &&
  process.env.FIREBASE_AUTH_EMULATOR_HOST, "Run with local Auth and Firestore emulators");
const app = initializeApp({ projectId }, `recipes-${randomUUID()}`);
const db = getFirestore(app);
const home = db.collection("households").doc(`recipes-${randomUUID()}`);
let member, outsider;
const tokens = new Map();
async function account() {
  const response = await fetch(`http://${process.env.FIREBASE_AUTH_EMULATOR_HOST}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake-key`,
    { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ returnSecureToken: true }) });
  const user = await response.json();
  const { uid } = await getAuth(app).verifyIdToken(user.idToken);
  tokens.set(uid, user.idToken);
  return uid;
}
before(async () => {
  [member, outsider] = await Promise.all([account(), account()]);
  await home.set({ type: "SHARED", memberIds: [member] });
});
after(async () => {
  await db.recursiveDelete(home);
  if (member) await recipeBudgetDocument(db, member).delete();
  await Promise.all([member, outsider].filter(Boolean).map(uid => getAuth(app).deleteUser(uid)));
  await deleteApp(app);
});
/** A successful Gemini body carrying the given recipes. */
const geminiResponse = recipes => new Response(JSON.stringify({
  candidates: [{ finishReason: "STOP", content: { parts: [{ text: JSON.stringify({ recipes }) }] } }] }));

test("real authenticated membership authorizes mapping; revocation and outsiders block HTTP", async () => {
  const data = { householdId: home.id, ingredients: ["milk"] };
  let calls = 0;
  const recipes = [{ title: "Soup", ingredients: [{ name: "milk", ownedIndex: 0 }, { name: "Salt", ownedIndex: null }] }];
  const transport = async () => { calls++; return geminiResponse(recipes); };
  await assert.rejects(suggestRecipes(db, null, data, () => "test-key", transport), { code: "unauthenticated" });
  await assert.rejects(suggestRecipes(db, outsider, data, () => "test-key", transport), { code: "permission-denied" });
  const result = await suggestRecipes(db, member, data, () => "test-key", transport);
  assert.equal(result.recipes[0].title, "Soup");
  assert.deepEqual(result.recipes[0].usedIngredients, [{ name: "milk" }]);
  assert.deepEqual(result.recipes[0].matchedIngredientIndexesV1, [0]);
  assert.deepEqual(result.recipes[0].missingIngredients, ["Salt"]);
  assert.equal(result.recipes[0].missingIngredientCount, 1);
  const stored = (await home.collection("generatedRecipes").doc(result.recipes[0].id).get()).data();
  assert.deepEqual({ ...stored, createdAt: undefined }, { title: "Soup",
    ingredients: [{ name: "milk" }, { name: "Salt" }], createdBy: member, createdAt: undefined });
  assert.ok(stored.createdAt instanceof Timestamp);
  await home.update({ memberIds: [] });
  await assert.rejects(suggestRecipes(db, member, data, () => "test-key", transport), { code: "permission-denied" });
  assert.equal(calls, 1);
});

test("Firestore rules let members read generated recipes and deny every client write", async () => {
  await home.update({ memberIds: [member] });
  const recipe = home.collection("generatedRecipes").doc(`rules-${randomUUID()}`);
  await recipe.set({ title: "Soup", ingredients: [{ name: "milk" }], createdBy: member });
  const root = `http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/projects/${projectId}/databases/(default)/documents/${recipe.parent.path}`;
  const body = JSON.stringify({ fields: { title: { stringValue: "Forged" }, createdBy: { stringValue: member } } });
  const status = async (uid, method, url) => (await fetch(url, { method, ...(method !== "GET" && { body }),
    headers: { "content-type": "application/json", ...(uid && { authorization: `Bearer ${tokens.get(uid)}` }) } })).status;
  for (const url of [`${root}/${recipe.id}`, root]) {
    assert.equal(await status(member, "GET", url), 200);
    for (const uid of [outsider, null]) assert.equal(await status(uid, "GET", url), 403);
  }
  for (const [method, url] of [["POST", `${root}?documentId=forged-${randomUUID()}`], ["PATCH", `${root}/${recipe.id}`],
    ["DELETE", `${root}/${recipe.id}`]]) assert.equal(await status(member, method, url), 403, method);
  assert.equal((await recipe.get()).data().title, "Soup");
});

test("membership lost or household recreated during the provider call stores nothing", async () => {
  const data = { householdId: home.id, ingredients: ["milk"] };
  const recipes = [{ title: "Soup", ingredients: [{ name: "milk", ownedIndex: 0 }] }];
  const changes = [
    () => home.update({ memberIds: [] }),
    async () => { await home.delete(); await home.set({ type: "SHARED", memberIds: [member] }); },
  ];
  for (const change of changes) {
    await home.set({ type: "SHARED", memberIds: [member] });
    await recipeBudgetDocument(db, member).delete();
    const before = (await home.collection("generatedRecipes").get()).size;
    const transport = async () => { await change(); return geminiResponse(recipes); };
    await assert.rejects(suggestRecipes(db, member, data, () => "test-key", transport), { code: "permission-denied" });
    assert.equal((await home.collection("generatedRecipes").get()).size, before);
  }
});
