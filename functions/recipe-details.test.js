// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { test, after } = require("node:test");
const assert = require("node:assert/strict");
const { randomUUID } = require("node:crypto");
const { initializeApp, deleteApp } = require("firebase-admin/app");
const { getFirestore } = require("firebase-admin/firestore");
const { getAuth } = require("firebase-admin/auth");
const { getRecipeDetails } = require("./recipe-details");
const { reserveRecipeDetail, detailBudgetRefs } = require("./recipe-detail-budget");
const { suggestRecipes } = require("./recipes");
const { recipeBudgetDocument } = require("./recipe-rate-limit");
const projectId = process.env.GCLOUD_PROJECT;
assert.ok(projectId?.startsWith("demo-") && process.env.FIRESTORE_EMULATOR_HOST && process.env.FIREBASE_AUTH_EMULATOR_HOST);
const app = initializeApp({ projectId }, "details-" + randomUUID());
const db = getFirestore(app); db.settings({ useBigInt: true }); const users = []; const refs = [];
after(async () => { await Promise.all(refs.map(ref => ref.delete())); await Promise.all(users.map(uid => getAuth(app).deleteUser(uid))); await deleteApp(app); });
test("opens a stored suggestion and enforces membership, quota and client rules", async () => {
  const auth = await fetch(`http://${process.env.FIREBASE_AUTH_EMULATOR_HOST}/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake`,
    { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ returnSecureToken: true }) });
  const token = await auth.json();
  const account = { uid: (await getAuth(app).verifyIdToken(token.idToken)).uid }; users.push(account.uid);
  const home = db.collection("households").doc("detail-" + randomUUID()); refs.push(home);
  await home.set({ memberIds: [account.uid] });
  refs.push(recipeBudgetDocument(db, account.uid));
  const suggestions = await suggestRecipes(db, account.uid,
    { householdId: home.id, ingredients: ["Rice"] }, () => "test", async () => {
      const text = JSON.stringify({
        recipes: [{ title: "Soup", ingredients: [{ name: "Rice", ownedIndex: 0 }] }],
      });
      return { ok: true, text: async () => JSON.stringify({
        candidates: [{ finishReason: "STOP", content: { parts: [{ text }] } }],
      }) };
    });
  assert.equal(suggestions.recipes.length, 1);
  const [{ id }] = suggestions.recipes;
  const recipe = home.collection("generatedRecipes").doc(id); refs.push(recipe);
  const budgets = detailBudgetRefs(db, account.uid); refs.push(...budgets);
  // New demo project for this test run; ensure the project counter starts empty.
  await budgets[1].delete();
  let calls = 0;
  const http = async (_, request) => {
    calls++;
    const [input] = JSON.parse(request.body).contents;
    assert.deepEqual(JSON.parse(input.parts[0].text), {
      title: "Soup", ingredients: [{ index: 0, name: "Rice" }],
    });
    const text = JSON.stringify({ ingredients: [{ index: 0, amount: 2, unit: "cups" }], steps: ["Simmer."] });
    return { ok: true, text: async () => JSON.stringify({
      candidates: [{ finishReason: "STOP", content: { parts: [{ text }] } }],
    }) };
  };
  const data = { householdId: home.id, recipeId: id };
  await assert.rejects(getRecipeDetails(db, null, data, () => "test", http), { code: "unauthenticated" });
  await assert.rejects(getRecipeDetails(db, "outsider", data, () => "test", http), { code: "permission-denied" });
  const result = await getRecipeDetails(db, account.uid, data, () => "test", http);
  assert.equal(result.id, id); assert.equal(calls, 1);
  assert.deepEqual(result.sections[0].steps, [{ number: 1, text: "Simmer." }]);
  const stored = (await recipe.get()).data();
  assert.deepEqual(stored.steps, ["Simmer."]);
  assert.deepEqual(stored.ingredients, [{ name: "Rice" }]);
  assert.equal(stored.detailIngredients[0].amount, 2n);
  assert.deepEqual(await getRecipeDetails(db, account.uid, data, () => "", http), result);
  assert.equal(calls, 1);
  await home.update({ memberIds: [] });
  await assert.rejects(getRecipeDetails(db, account.uid, data, () => "test", http), { code: "permission-denied" });
  assert.equal(calls, 1);
  const first = (await budgets[0].get()).data();
  const now = () => Number(first.lastAcceptedAt) + 2000;
  const concurrent = await Promise.allSettled(Array.from({ length: 6 }, () => reserveRecipeDetail(db, account.uid, now)));
  assert.equal(concurrent.filter(r => r.status === "fulfilled").length, 1);
  for (const result of concurrent.filter(r => r.status === "rejected")) {
    assert.equal(result.reason.details.reason, "cooldown");
    assert.equal(typeof result.reason.details.retryAfterMillis, "number");
    assert.doesNotThrow(() => JSON.stringify(result.reason.details));
  }
  assert.equal(Number((await budgets[0].get()).data().count), new Date(now()).toISOString().slice(0,10) === first.day ? 2 : 1);
  // The REST client cannot read or write the Admin-only budget collection under existing rules.
  const path = `http://${process.env.FIRESTORE_EMULATOR_HOST}/v1/projects/${projectId}/databases/(default)/documents/${budgets[0].path}`;
  for (const method of ["GET", "PATCH"]) {
    const response = await fetch(path, { method, headers: { authorization: `Bearer ${token.idToken}`, "content-type": "application/json" }, ...(method === "PATCH" ? { body: JSON.stringify({ fields: {} }) } : {}) });
    assert.equal(response.status, 403);
  }
});

test("revocation during a partial generation denies the response and leaves the recipe uncached", async () => {
  const uid = "revoked-" + randomUUID();
  const home = db.collection("households").doc(uid);
  const recipe = home.collection("generatedRecipes").doc("12");
  refs.push(home, recipe, ...detailBudgetRefs(db, uid));
  await home.set({ memberIds: [uid] });
  await recipe.set({ title: "Soup", ingredients: [{ name: "Rice" }] });

  const data = { householdId: home.id, recipeId: recipe.id };
  await assert.rejects(getRecipeDetails(db, uid, data, () => "test", async () => {
    await home.update({ memberIds: [] });
    const text = JSON.stringify({
      ingredients: [{ index: 0, amount: 2, unit: "cups" }],
      steps: ["Simmer.", " "],
    });
    return { ok: true, text: async () => JSON.stringify({
      candidates: [{ finishReason: "STOP", content: { parts: [{ text }] } }],
    }) };
  }), { code: "permission-denied" });
  const stored = (await recipe.get()).data();
  assert.equal(stored.steps, undefined);
  assert.equal(stored.detailIngredients, undefined);
});
