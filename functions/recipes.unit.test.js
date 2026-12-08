// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { suggestRecipes, MISSING_NAME_REASONS, PARAM_NUMBER, PARAM_RANKING, RANKING_MINIMIZE_MISSING } = require("./recipes");
const secret = "test-secret-not-a-real-key";
const data = { householdId: "home", ingredients: ["milk", "apple"] };
const row = { id: 12, title: "Soup", image: "https://example.org/soup.jpg", usedIngredientCount: 2, missedIngredientCount: 1, missedIngredients: [{ name: "salt" }] };
const db = (members = ["alice"]) => {
  const budgets = new Map();
  return {
    budgets,
    collection(name) {
      assert.ok(["households", "recipeRequestBudgets"].includes(name));
      return { doc(id) {
        if (name === "households") {
          assert.ok(["home", "other-home"].includes(id));
          return { get: async () => ({ data: () => members === null ? undefined : { memberIds: members } }) };
        }
        return { id };
      } };
    },
    async runTransaction(run) {
      const writes = [];
      const result = await run({
        get: async ref => ({ exists: budgets.has(ref.id), data: () => budgets.get(ref.id) }),
        set: (ref, value) => writes.push([ref.id, value]),
      });
      writes.forEach(([id, value]) => budgets.set(id, value));
      return result;
    },
  };
};
const response = (rows = [row], status = 200) => ({ ok: status === 200, status, text: async () => JSON.stringify(rows) });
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
    ...[null, 1, " ", "a".repeat(81), "milk\n"].map(name => ({ ...data, ingredients: [name] }))];
  for (const payload of invalid)
    await assert.rejects(suggestRecipes(db(), "alice", payload, () => secret, () => assert.fail()), { code: "invalid-argument" });
});

test("maps only the application contract and keeps the key out of URLs and responses", async () => {
  const result = await call(async (url, options) => {
    assert.equal(url.origin, "https://api.spoonacular.com");
    assert.equal(url.pathname, "/recipes/findByIngredients");
    assert.equal(url.searchParams.get("ingredients"), "milk,apple");
    assert.equal(url.searchParams.get(PARAM_NUMBER), "10");
    assert.equal(url.searchParams.get(PARAM_RANKING), RANKING_MINIMIZE_MISSING);
    assert.equal(options.headers["x-api-key"], secret);
    assert.equal(options.redirect, "error");
    assert.equal(url.toString().includes(secret), false);
    return response([{ ...row, providerSecret: secret }]);
  });
  assert.deepEqual(result, { recipes: [{ id: "12", title: "Soup", imageUrl: row.image,
    matchingIngredientCount: 2, missingIngredientCount: 1, missingIngredients: ["salt"] }] });
  assert.equal(JSON.stringify(result).includes(secret), false);
  assert.deepEqual(await call(async () => response([])), { recipes: [] });
  assert.equal((await call(async () => response([{ ...row, image: undefined }]))).recipes[0].imageUrl, null);
});

test("provider errors, quota and invalid payloads expose only safe errors", async () => {
  for (const status of [401, 402, 429, 500]) {
    const expected = [402, 429].includes(status) ? "resource-exhausted" : "internal";
    await assert.rejects(call(async () => response({ secret }, status)), error =>
      error.code === expected && !JSON.stringify(error).includes(secret));
  }
  const invalid = [{}, [null], [{ ...row, id: 1.5 }], [{ ...row, title: "" }],
    [{ ...row, missedIngredientCount: -1 }], [{ ...row, image: "file:///secret" }], [row, row], Array(11).fill(row)];
  for (const rows of invalid) await assert.rejects(call(async () => response(rows)), { code: "data-loss" });
  for (const [transport, code] of [[async () => { throw Error(secret); }, "internal"],
    [async () => ({ ok: true, text: async () => secret }), "data-loss"],
    [async () => ({ ok: true, text: async () => "x".repeat(1000001) }), "data-loss"]])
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
      if (hangInBody) return { ok: true, text: () => new Promise(() => {}) };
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

test("missing ingredient names are forwarded in provider order for zero, one and many", async () => {
  for (const names of [[], ["salt"], ["salt", "onion", "pepper"]]) {
    const result = await call(async () => response([{ ...row, missedIngredientCount: names.length,
      missedIngredients: names.map(name => ({ name, unusedProviderField: secret })) }]));
    assert.deepEqual(result.recipes[0].missingIngredients, names);
    assert.equal(JSON.stringify(result).includes(secret), false);
  }
});

test("malformed cosmetic names degrade only their row with safe diagnostics", async () => {
  for (const [missing, reason] of [[null, MISSING_NAME_REASONS.NOT_LIST], ["salt", MISSING_NAME_REASONS.NOT_LIST],
    [[], MISSING_NAME_REASONS.COUNT_MISMATCH], [[{ name: "salt" }, { name: "onion" }], MISSING_NAME_REASONS.COUNT_MISMATCH],
    ...[[{ name: "" }], [{ name: 12 }], [{}], [{ name: "  " + "x".repeat(201) + "  " }],
      [{ name: "   " }], [null]].map(names => [names, MISSING_NAME_REASONS.INVALID_NAME])]) {
    const diagnostics = [];
    const result = await suggestRecipes(db(), "alice", data, () => secret,
      async () => response([row, { ...row, id: 13, missedIngredients: missing }, { ...row, id: 14 }]),
      100, (id, why) => diagnostics.push({ id, reason: why }));
    assert.deepEqual(result.recipes.map(r => r.id), ["12", "13", "14"]);
    assert.equal(result.recipes[1].missingIngredientCount, 1);
    assert.equal(Object.hasOwn(result.recipes[1], "missingIngredients"), false);
    assert.deepEqual(result.recipes[0].missingIngredients, ["salt"]);
    assert.deepEqual(result.recipes[2].missingIngredients, ["salt"]);
    assert.deepEqual(diagnostics, [{ id: "13", reason }]);
  }
});

test("ingredient name boundary accepts 200 characters and trims padding", async () => {
  for (const [raw, expected] of [["x".repeat(200), "x".repeat(200)], [" salt ", "salt"], ["  " + "x".repeat(200) + "  ", "x".repeat(200)]]) {
    const result = await call(async () => response([{ ...row, missedIngredientCount: 1, missedIngredients: [{ name: raw }] }]));
    assert.deepEqual(result.recipes[0].missingIngredients, [expected]);
  }
 });

test("invalid count still rejects a batch even with malformed cosmetic names", async () => {
  await assert.rejects(call(async () => response([row,
    { ...row, id: 13, missedIngredientCount: -1, missedIngredients: null }])), error => {
    assert.equal(error.code, "data-loss"); assert.equal(error.details.reason, "malformed"); return true;
  });
});

test("used ingredient contract forwards only names and preserves optional legacy usage", async () => {
  for (const names of [[], ["milk"], ["milk", "apple"]]) {
    const result = await call(async () => response([{ ...row, usedIngredientCount: names.length,
      usedIngredients: names.map(name => ({ name, id: 12, originalName: "not a query mapping", secret })) }]));
    assert.deepEqual(result.recipes[0].usedIngredients, names.map(name => ({ name })));
    assert.equal(JSON.stringify(result).includes(secret), false);
  }
  const legacy = await call(async () => response([row]));
  assert.equal(Object.hasOwn(legacy.recipes[0], "usedIngredients"), false);
});

test("malformed used ingredients degrade only their card and report a fixed reason", async () => {
  const good = { ...row, id: 13, usedIngredients: [{ name: " milk " }, { name: " " + "x".repeat(200) + " " }] };
  const legacy = { ...row, id: 14 };
  for (const [used, reason] of [
    [null, "used-not-list"], ["milk", "used-not-list"], [[], "used-count-mismatch"],
    [[{ name: "milk" }], "used-count-mismatch"],
    [[{ name: "milk" }, {}], "used-invalid-name"],
    [[{ name: "" }, { name: "apple" }], "used-invalid-name"],
    [[{ name: "x".repeat(201) }, { name: "apple" }], "used-invalid-name"],
  ]) {
    const diagnostics = [];
    const { recipes } = await suggestRecipes(db(), "alice", data, () => secret,
      async () => response([good, { ...row, usedIngredients: used }, legacy]), 100,
      (...args) => diagnostics.push(args));
    assert.deepEqual(recipes.map(recipe => recipe.id), ["13", "12", "14"]);
    assert.deepEqual(recipes[0].usedIngredients, [{ name: "milk" }, { name: "x".repeat(200) }]);
    assert.equal(recipes[1].matchingIngredientCount, 2);
    assert.deepEqual(recipes[1].missingIngredients, ["salt"]);
    assert.equal(Object.hasOwn(recipes[1], "usedIngredients"), false);
    assert.equal(Object.hasOwn(recipes[2], "usedIngredients"), false);
    assert.deepEqual(diagnostics, [["12", reason]]);
  }
});
