// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { suggestRecipes, CALLABLE_TIMEOUT_SECONDS } = require("./recipes");
const { GEMINI_URL } = require("./gemini-recipes");
const secret = "test-secret-not-a-real-key";
const data = { householdId: "home", ingredients: ["milk", "apple"] };
const generated = { title: "Soup", ingredients: [{ name: "milk", ownedIndex: 0 }, { name: "salt", ownedIndex: null }] };
/**
 * In-memory Firestore: `household.members` (null = deleted) and `household.createTime` can be
 * changed while a call runs. Transactions read budgets or the household and apply sets/creates.
 */
const db = (members = ["alice"]) => {
  const budgets = new Map();
  const stored = new Map();
  const household = { members, createTime: { isEqual: other => other === household.createTime } };
  const homeSnapshot = ref => ({
    ref, exists: household.members !== null, createTime: household.members === null ? undefined : household.createTime,
    data: () => household.members === null ? undefined : { memberIds: household.members },
  });
  return {
    budgets, stored, household, transactions: 0,
    collection(name) {
      assert.ok(["households", "recipeRequestBudgets"].includes(name));
      return { doc(id) {
        if (name === "households") {
          assert.ok(["home", "other-home"].includes(id));
          const ref = {
            household: true,
            get: async () => homeSnapshot(ref),
            collection: sub => ({ doc: recipeId => ({ path: `households/${id}/${sub}/${recipeId}` }) }),
          };
          return ref;
        }
        return { id, slots: budgets };
      } };
    },
    async runTransaction(run) {
      this.transactions++;
      const writes = [];
      const creates = [];
      const snapshot = ref => ref.household ? homeSnapshot(ref) :
        ({ exists: ref.slots.has(ref.id), data: () => ref.slots.get(ref.id) });
      const result = await run({ get: async ref => snapshot(ref), set: (ref, value) => writes.push([ref, value]),
        create: (ref, value) => creates.push([ref.path, value]) });
      writes.forEach(([{ id, slots }, value]) => slots.set(id, value));
      creates.forEach(([path, value]) => stored.set(path, value));
      return result;
    },
  };
};
const envelope = recipes => JSON.stringify({ candidates: [{ finishReason: "STOP",
  content: { parts: [{ text: JSON.stringify({ recipes }) }] } }] });
const response = (recipes = [generated], status = 200) => new Response(envelope(recipes), { status });
const call = transport => suggestRecipes(db(), "alice", data, () => secret, transport, 100);

test("auth and membership failures never call the provider", async () => {
  const never = () => assert.fail("Provider must not be called");
  await assert.rejects(suggestRecipes(db(), null, data, never, never), { code: "unauthenticated" });
  for (const members of [[], ["bob"], null])
    await assert.rejects(suggestRecipes(db(members), "alice", data, never, never), { code: "permission-denied" });
});

test("bounds and validates the complete request", async () => {
  const invalid = [null, [], {}, { ...data, extra: true }, { ...data, householdId: "../home" },
    { ...data, ingredients: [] }, { ...data, ingredients: Array(51).fill("milk") },
    { householdId: "home" }, { ingredients: ["milk"] },
    ...[0, 16, 1.5, "15", null].map(resultLimit => ({ ...data, resultLimit })),
    ...[null, 1, " ", "a".repeat(81), "milk\n"].map(name => ({ ...data, ingredients: [name] }))];
  for (const payload of invalid)
    await assert.rejects(suggestRecipes(db(), "alice", payload, () => secret, () => assert.fail()), { code: "invalid-argument" });
});

test("maps only the application contract and keeps the key out of URLs and responses", async () => {
  const store = db();
  const result = await suggestRecipes(store, "alice", data, () => secret, async (url, options) => {
    assert.equal(url, GEMINI_URL);
    assert.equal(options.method, "POST");
    assert.equal(options.headers["x-goog-api-key"], secret);
    assert.equal(options.redirect, "error");
    assert.equal(url.includes(secret), false);
    assert.equal(options.body.includes(secret), false);
    return response([{ ...generated, providerSecret: secret }]);
  }, 100);
  assert.equal(result.recipes.length, 1);
  const [{ id, ...recipe }] = result.recipes;
  assert.match(id, /^\d{16}$/);
  assert.deepEqual(recipe, { title: "Soup", imageUrl: null, matchingIngredientCount: 1,
    missingIngredientCount: 1, missingIngredients: ["salt"], usedIngredients: [{ name: "milk" }],
    matchedIngredientIndexesV1: [0] });
  assert.equal(JSON.stringify(result).includes(secret), false);
  assert.equal(store.stored.get(`households/home/generatedRecipes/${id}`).createdBy, "alice");
  assert.deepEqual(await call(async () => response([])), { recipes: [] });
});

test("provider errors, quota and invalid payloads expose only safe errors", async () => {
  for (const status of [401, 402, 429, 500]) {
    const expected = [402, 429].includes(status) ? "resource-exhausted" : "internal";
    await assert.rejects(call(async () => response({ secret }, status)), error =>
      error.code === expected && !JSON.stringify(error).includes(secret));
  }
  const invalid = [{}, [null], [{ ...generated, title: "" }],
    [{ ...generated, ingredients: [{ name: "milk", ownedIndex: 1.5 }] }], Array(16).fill(generated)];
  for (const recipes of invalid) await assert.rejects(call(async () => response(recipes)), { code: "data-loss" });
  for (const [transport, code] of [[async () => { throw Error(secret); }, "internal"],
    [async () => new Response(secret), "data-loss"],
    [async () => new Response("x".repeat(1000001)), "data-loss"]])
    await assert.rejects(call(transport), error => error.code === code && !JSON.stringify(error).includes(secret));
  await assert.rejects(suggestRecipes(db(), "alice", data, () => "", () => assert.fail()), { code: "failed-precondition" });
  await assert.rejects(suggestRecipes({ collection: () => { throw Error(secret); } }, "alice", data, () => secret),
    error => error.code === "internal" && !JSON.stringify(error).includes(secret));
});

test("timeout bounds both the HTTP request and reading its response body", async () => {
  for (const hangInBody of [false, true]) {
    let signal;
    const transport = async (_, options) => {
      signal = options.signal;
      if (hangInBody) return new Response(new ReadableStream({ pull: () => new Promise(() => {}) }));
      return new Promise(() => {});
    };
    await assert.rejects(suggestRecipes(db(), "alice", data, () => secret, transport, 10), { code: "deadline-exceeded" });
    assert.equal(signal.aborted, true);
  }
});


test("invalid, unauthorized and unconfigured calls never reserve budget", async () => {
  const never = () => assert.fail("No HTTP expected");
  for (const [uid, payload, key, members, code] of [
    [null, data, () => secret, ["alice"], "unauthenticated"],
    ["alice", { ...data, ingredients: [] }, () => secret, ["alice"], "invalid-argument"],
    ["alice", data, () => secret, ["bob"], "permission-denied"],
    ["alice", data, () => "", ["alice"], "failed-precondition"],
  ]) {
    const store = db(members);
    let reservations = 0;
    store.runTransaction = () => { reservations++; throw Error("Must not reserve"); };
    await assert.rejects(suggestRecipes(store, uid, payload, key, never), { code });
    assert.equal(reservations, 0);
    assert.equal(store.budgets.size, 0);
  }
});

test("reservation failure prevents HTTP and hides storage diagnostics", async () => {
  const store = db();
  store.runTransaction = async () => { throw Error(secret); };
  let calls = 0;
  await assert.rejects(suggestRecipes(store, "alice", data, () => secret, () => { calls++; return response([]); }),
    error => error.code === "internal" && !JSON.stringify(error).includes(secret));
  assert.equal(calls, 0);
});

test("household and ingredient changes cannot bypass a UID reservation", async () => {
  const store = db();
  let calls = 0;
  const http = async () => { calls++; return response([]); };
  await suggestRecipes(store, "alice", data, () => secret, http);
  await assert.rejects(suggestRecipes(store, "alice", { householdId: "other-home", ingredients: ["rice"] },
    () => secret, http), { code: "resource-exhausted" });
  assert.equal(calls, 1);
  assert.equal(store.budgets.size, 1);
});

test("provider failures and timeouts never refund a committed reservation", async () => {
  for (const timedOut of [false, true]) {
    const store = db();
    let calls = 0;
    const http = async () => { calls++; return timedOut ? new Promise(() => {}) : response({}, 500); };
    await assert.rejects(suggestRecipes(store, "alice", data, () => secret, http, 10),
      { code: timedOut ? "deadline-exceeded" : "internal" });
    assert.equal([...store.budgets.values()][0].count, 1);
    await assert.rejects(suggestRecipes(store, "alice", data, () => secret, http, 10), { code: "resource-exhausted" });
    assert.equal(calls, 1);
  }
});

test("an exhausted callable budget stops provider dispatch and returns the typed timeout", async () => {
  const store = db();
  let now = 0;
  const reserve = store.runTransaction.bind(store);
  store.runTransaction = async run => {
    const result = await reserve(run);
    now = CALLABLE_TIMEOUT_SECONDS * 1000;
    return result;
  };
  const never = () => assert.fail("Expired call must not reach a provider");
  await assert.rejects(suggestRecipes(store, "alice", data, () => secret, never, undefined, { now: () => now }),
    error => error.code === "deadline-exceeded" && error.details.reason === "timeout");
});

test("the callable passes the disconnect signal and binds only the Gemini secret", async t => {
  const { suggestRecipes: callable } = require("./index");
  const recipes = require("./recipes");
  const stop = new AbortController();
  t.after(() => {
    const { deleteApp, getApps } = require("firebase-admin/app");
    return Promise.all(getApps().map(deleteApp));
  });
  t.mock.method(recipes, "suggestRecipes", async (_, uid, payload, key, transport, timeout, options) => {
    assert.equal(uid, "alice");
    assert.equal(payload, data);
    assert.equal(options.signal, stop.signal);
    return { recipes: [] };
  });
  const req = { auth: { uid: "alice" }, data };
  assert.deepEqual(await callable.run(req, { signal: stop.signal }), { recipes: [] });
  assert.equal(callable.__endpoint.timeoutSeconds, 30);
  assert.equal(CALLABLE_TIMEOUT_SECONDS, 30);
  assert.deepEqual(callable.__endpoint.secretEnvironmentVariables, [{ key: "GEMINI_API_KEY" }]);
});

const suggest = (recipes, ingredients = ["milk", " apple ", "rice"], store = db()) =>
  suggestRecipes(store, "alice", { householdId: "home", ingredients }, () => secret, async () => response(recipes), 100);
const owned = (...rows) => rows.map(([name, ownedIndex]) => ({ name, ownedIndex }));

test("server computes matches from range-checked indexes and ignores model counts", async () => {
  const mixed = { title: "Mixed", matchingIngredientCount: 9, missingIngredientCount: 0, usedIngredients: [{ name: "x" }],
    ingredients: owned(["Rice", 2], ["Milk", 0], ["Past end", 3], ["Negative", -1], ["Milk again", 0], ["Salt", null]) };
  const all = { title: "All owned", ingredients: owned(["Apple", 1], ["Milk", 0]) };
  const none = { title: "None owned", ingredients: owned(["Flour", null], ["Egg", null]) };
  const { recipes } = await suggest([mixed, all, none]);
  assert.deepEqual(recipes.map(({ id, imageUrl, ...card }) => card), [
    { title: "All owned", matchingIngredientCount: 2, missingIngredientCount: 0, missingIngredients: [],
      usedIngredients: [{ name: "milk" }, { name: "apple" }], matchedIngredientIndexesV1: [0, 1] },
    { title: "None owned", matchingIngredientCount: 0, missingIngredientCount: 2, missingIngredients: ["Flour", "Egg"],
      usedIngredients: [], matchedIngredientIndexesV1: [] },
    { title: "Mixed", matchingIngredientCount: 2, missingIngredientCount: 3,
      missingIngredients: ["Past end", "Negative", "Salt"], usedIngredients: [{ name: "milk" }, { name: "rice" }],
      matchedIngredientIndexesV1: [0, 2] },
  ]);
  assert.ok(recipes.every(r => r.imageUrl === null && r.usedIngredients.length === r.matchingIngredientCount));
});

test("orders by fewest missing and keeps model order on ties", async () => {
  const card = (title, missing) => ({ title, ingredients: owned(["Milk", 0], ...Array(missing).fill(["Salt", null])) });
  const { recipes } = await suggest([card("Two", 2), card("TieA", 1), card("TieB", 1), card("TieC", 1), card("Zero", 0)]);
  assert.deepEqual(recipes.map(r => r.title), ["Zero", "TieA", "TieB", "TieC", "Two"]);
});

test("stores each returned recipe under its id with server-set author and time", async () => {
  const { FieldValue } = require("firebase-admin/firestore");
  const store = db();
  const rows = [{ title: "Soup", ingredients: owned(["Milk", 0], ["Salt", null], ["Milk", 0]) },
    { title: "Pie", ingredients: owned(["Apple", 1]) }];
  const { recipes } = await suggest(rows, undefined, store);
  assert.equal(store.stored.size, 2);
  for (const { id, title } of recipes) {
    const doc = store.stored.get(`households/home/generatedRecipes/${id}`);
    const expected = rows.find(row => row.title === title).ingredients.map(({ name }) => ({ name }));
    assert.deepEqual(Object.keys(doc).sort(), ["createdAt", "createdBy", "ingredients", "title"]);
    assert.equal(doc.title, title);
    assert.deepEqual(doc.ingredients, expected);
    assert.equal(doc.createdBy, "alice");
    assert.ok(doc.createdAt.isEqual(FieldValue.serverTimestamp()));
  }
  store.budgets.clear();
  const before = store.transactions;
  assert.deepEqual(await suggest([], undefined, store), { recipes: [] });
  assert.equal(store.transactions, before + 1, "Only the budget reservation runs for an empty result");
  assert.equal(store.stored.size, 2);
});

test("a failed commit returns no recipes, keeps the charge and exposes the cooldown", async () => {
  const store = db();
  const reserve = store.runTransaction.bind(store);
  let transactions = 0;
  // The first transaction reserves the budget; the second, which stores the recipes, fails.
  store.runTransaction = async run => {
    if (++transactions === 2) throw Error(secret);
    return reserve(run);
  };
  await assert.rejects(suggest([generated], undefined, store), error =>
    error.code === "internal" && error.details.reason === "service" &&
    Number.isSafeInteger(error.details.retryAfterMillis) && !JSON.stringify(error).includes(secret));
  assert.equal([...store.budgets.values()][0].count, 1);
  await assert.rejects(suggest([generated], undefined, store), { code: "resource-exhausted" });
});

test("recipe ids span 16 digits, pass the details id check and are redrawn on a clash", async t => {
  const crypto = require("node:crypto");
  const { recipeId } = require("./recipe-details");
  for (const [draw, expected] of [[() => 0, "1000000000000000"], [(min, max) => max - 1, "1281474976710654"]]) {
    const random = t.mock.method(crypto, "randomInt", draw);
    const [{ id }] = (await suggest([generated])).recipes;
    assert.equal(id, expected);
    assert.ok(recipeId(id));
    assert.deepEqual(random.mock.calls[0].arguments, [0, 2 ** 48 - 1]);
    random.mock.restore();
  }
  const draws = [5, 5, 7];
  const random = t.mock.method(crypto, "randomInt", () => draws.shift());
  const store = db();
  const ids = (await suggest([generated, generated], undefined, store)).recipes.map(r => r.id);
  assert.deepEqual(ids, ["1000000000000005", "1000000000000007"]);
  assert.equal(random.mock.callCount(), 3);
  assert.deepEqual([...store.stored.keys()], ids.map(id => `households/home/generatedRecipes/${id}`));
});

test("sends the opted-in limit, and 10 when a client sends none", async () => {
  for (const [payload, limit] of [[data, 10], [{ ...data, resultLimit: 15 }, 15], [{ ...data, resultLimit: 1 }, 1]]) {
    let maxItems;
    await suggestRecipes(db(), "alice", payload, () => secret, async (_, options) => {
      maxItems = JSON.parse(options.body).generationConfig.responseJsonSchema.properties.recipes.maxItems;
      return response(Array(limit).fill(generated));
    }, 100);
    assert.equal(maxItems, limit);
  }
  await assert.rejects(call(async () => response(Array(11).fill(generated))), { code: "data-loss" });
});

test("membership is re-checked in the storing transaction", async () => {
  const changes = {
    "caller removed": household => { household.members = ["bob"]; },
    "household deleted": household => { household.members = null; },
    "household recreated": household => { household.createTime = { isEqual: () => false }; },
  };
  for (const [name, change] of Object.entries(changes)) {
    const store = db();
    const result = suggestRecipes(store, "alice", data, () => secret, async () => {
      change(store.household);
      return response();
    }, 100);
    await assert.rejects(result, error => error.code === "permission-denied" && error.details.reason === "access", name);
    assert.equal(store.stored.size, 0, name);
    assert.equal([...store.budgets.values()][0].count, 1, name);
  }
});
