// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { suggestRecipes, CALLABLE_TIMEOUT_SECONDS, MAX_INGREDIENTS, MAX_INGREDIENT_NAME_LENGTH,
  MISSING_NAME_REASONS, PARAM_NUMBER, PARAM_RANKING, RANKING_MINIMIZE_MISSING } = require("./recipes");
const fixtures = require("../docs/recipes/ingredient-normalization-v1.fixtures.json");
const { $defs: schema } = require("../docs/recipes/ingredient-normalization-v1.schema.json");
const secret = "test-secret-not-a-real-key";
const groqSecret = "test-groq-key";
const groqTypo = "pommee de tterrre";
const data = { householdId: "home", ingredients: ["milk", "apple"] };
const row = { id: 12, title: "Soup", image: "https://example.org/soup.jpg", usedIngredientCount: 2, missedIngredientCount: 1, missedIngredients: [{ name: "salt" }] };
const db = (members = ["alice"]) => {
  const budgets = new Map();
  const normalizationBudgets = new Map();
  const counters = { recipe: 0, groq: 0 };
  return {
    budgets, normalizationBudgets, counters,
    collection(name) {
      assert.ok(["households", "recipeRequestBudgets", "ingredientNormalizationBudgets"].includes(name));
      return { doc(id) {
        if (name === "households") {
          assert.ok(["home", "other-home"].includes(id));
          return { get: async () => ({ data: () => members === null ? undefined : { memberIds: members } }) };
        }
        return { id, slots: name === "recipeRequestBudgets" ? budgets : normalizationBudgets };
      } };
    },
    async runTransaction(run) {
      const writes = [];
      const snapshot = ({ id, slots }) => ({ exists: slots.has(id), data: () => slots.get(id) });
      const result = await run({
        get: async ref => { counters.recipe++; return snapshot(ref); },
        getAll: async (...refs) => { counters.groq++; return refs.map(snapshot); },
        set: (ref, value) => writes.push([ref, value]),
      });
      if (writes.some(([ref]) => ref.slots === normalizationBudgets)) {
        await this.beforeNormalizationCommit?.();
      }
      writes.forEach(([{ id, slots }, value]) => slots.set(id, value));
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
  const invalid = [null, [], {}, { ...data, extra: true },
    ...[0, 2, true, "1", null].map(groqDisclosureVersion => ({ ...data, groqDisclosureVersion })), { ...data, householdId: "../home" },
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
    matchingIngredientCount: 2, missingIngredientCount: 1, missingIngredients: ["salt"],
    matchedIngredientIndexesV1: [] }] });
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
  assert.deepEqual(legacy.recipes[0].matchedIngredientIndexesV1, []);
});

test("malformed used ingredients degrade only their card and report a fixed reason", async () => {
  const good = { ...row, id: 13, usedIngredients: [{ name: " milk " }, { name: " " + "x".repeat(200) + " " }] };
  const legacy = { ...row, id: 14 };
  for (const [used, reason] of [
    [null, "used-not-list"], ["milk", "used-not-list"], [[], "used-count-mismatch"],
    [[{ name: "milk" }], "used-count-mismatch"],
    [[{ name: "milk" }, {}], "used-invalid-name"],
    [[{ name: "" }, { name: "apple" }], "used-invalid-name"],
    [[{ name: "milk\n" }, { name: "apple" }], "used-invalid-name"],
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
    assert.deepEqual(recipes.map(recipe => recipe.matchedIngredientIndexesV1), [[0], [], []]);
    assert.equal(Object.hasOwn(recipes[2], "usedIngredients"), false);
    assert.deepEqual(diagnostics, [["12", reason]]);
  }
});

function request(store, ingredients, transport, options, diagnostic) {
  return suggestRecipes(store, "alice", { ...data, ingredients, ...(options?.groqKey && { groqDisclosureVersion: 1 }) },
    () => secret, transport, undefined, diagnostic, options);
}

function using(...names) {
  return { ...row, usedIngredientCount: names.length, usedIngredients: names.map(name => ({ name })) };
}

function groqResponse(proposals) {
  return { ok: true, json: async () => ({ choices: [{
    finish_reason: "stop", message: { content: JSON.stringify({ proposals }) },
  }] }) };
}

function assertWireIndexes(indexes, submittedCount) {
  assert.ok(Array.isArray(indexes));
  assert.ok(indexes.length <= schema.matchedIngredientIndexesV1.maxItems);
  for (const [position, index] of indexes.entries()) {
    assert.ok(Number.isInteger(index) && index >= schema.index.minimum &&
      index <= schema.index.maximum && index < submittedCount);
    assert.ok(position === 0 || indexes[position - 1] < index);
  }
}

for (const fixture of fixtures.queryCases) {
  test(`V1 callable query: ${fixture.case}`, async () => {
    const store = db();
    const inputs = [];
    let calls = 0;
    let keyReads = 0;
    const result = await request(store, fixture.items.map(({ name }) => name), async url => {
      calls++;
      assert.equal(url.searchParams.get("ingredients"), fixture.fallbackSearchNames.join(","));
      return response([using(...fixture.items.map(({ name }) => name))]);
    }, {
      createNormalizer: () => ({ normalizeBatch: async items => {
        inputs.push(...items);
        throw Error("normalizer unavailable");
      } }),
      groqKey: () => { keyReads++; return groqSecret; },
      groqTransport: () => assert.fail("No fallback HTTP expected"),
    });
    assert.deepEqual(inputs, fixture.normalizerItems);
    assert.equal(calls, fixture.spoonacularCalls);
    assert.deepEqual(store.counters, { recipe: fixture.spoonacularReservations, groq: 0 });
    assert.equal(keyReads, fixture.spoonacularCalls);
    if (fixture.response) assert.deepEqual(result, fixture.response);
    else {
      const indexes = result.recipes[0].matchedIngredientIndexesV1;
      assertWireIndexes(indexes, fixture.items.length);
      assert.deepEqual(indexes, fixture.eligibleIndexes);
    }
  });
}

test("all-excluded input still requires a valid request and authorized household", async () => {
  const never = () => assert.fail("Must not call provider");
  await assert.rejects(request(db(["bob"]), ["salt,pepper"], never), { code: "permission-denied" });
  for (const fixture of fixtures.invalidInputCases) {
    const store = db();
    const ingredients = ["salt,pepper", ...fixture.items.map(({ name }) => name)];
    await assert.rejects(request(store, ingredients, never), { code: fixture.expectedError });
    assert.deepEqual(store.counters, { recipe: 0, groq: 0 });
  }
});

test("V1 callable cards match the shared canonical and malformed usage fixtures", async () => {
  const ingredients = fixtures.recipeSnapshot.submittedNames;
  const cases = fixtures.recipeCases.filter(fixture =>
    fixture.handling === "use-indexes" && Object.hasOwn(fixture, "usedIngredients"));
  const diagnostics = [];
  const { recipes } = await request(db(), ingredients, async url => {
    assert.equal(url.searchParams.get("ingredients"), fixtures.batches[0].searchNames.join(","));
    return response(cases.map((fixture, index) => ({
      ...row, id: index + 1, usedIngredientCount: fixture.matchingIngredientCount,
      usedIngredients: fixture.usedIngredients,
    })));
  }, {}, (id, reason) => diagnostics.push([id, reason]));
  assert.equal(recipes.length, cases.length);
  for (const [index, recipe] of recipes.entries()) {
    const fixture = cases[index];
    assertWireIndexes(recipe.matchedIngredientIndexesV1, ingredients.length);
    assert.deepEqual(recipe.matchedIngredientIndexesV1, fixture.matchedIngredientIndexesV1);
    assert.equal(recipe.matchingIngredientCount, fixture.matchingIngredientCount);
    if (["malformed provider usage", "provider usage count mismatch"].includes(fixture.case)) {
      assert.equal(Object.hasOwn(recipe, "usedIngredients"), false);
    }
  }
  assert.deepEqual(diagnostics, [["2", "used-invalid-name"], ["3", "used-count-mismatch"]]);
});

test("canonical matches expand to sparse indexes and unknown names match only as whole names", async () => {
  const ingredients = ["pome de terre", "sel, poivre", "potato", "ZQXVF  MIX", "green onion", "cream"];
  let calls = 0;
  const { recipes } = await request(db(), ingredients, async url => {
    calls++;
    assert.equal(url.searchParams.get("ingredients"), "potato,ZQXVF  MIX,green onion,cream");
    return response([
      { ...using("zqxvf mix", "potatoes", "potato", "cream"), title: "Green onion and sel, poivre" },
      { ...using("red zqxvf mix", "sweet potato", "onion", "heavy cream"), id: 13 },
      { ...using("sel, poivre"), id: 14 },
    ]);
  });
  assert.equal(calls, 1);
  assert.deepEqual(recipes.map(recipe => recipe.matchedIngredientIndexesV1), [[0, 2, 3, 5], [], []]);
  recipes.forEach(recipe => assertWireIndexes(recipe.matchedIngredientIndexesV1, ingredients.length));
});

test("V1 schema bounds agree with the callable's index and UTF-16 limits", async () => {
  assert.equal(MAX_INGREDIENTS, schema.items.maxItems);
  assert.equal(MAX_INGREDIENTS, schema.matchedIngredientIndexesV1.maxItems);
  assert.equal(MAX_INGREDIENTS - 1, schema.index.maximum);
  assert.equal(MAX_INGREDIENT_NAME_LENGTH, schema.name.maxLength);
  assert.equal(MAX_INGREDIENT_NAME_LENGTH, schema.searchName.maxLength);
  const longest = "🫛".repeat(MAX_INGREDIENT_NAME_LENGTH / 2);
  const ingredients = [...Array(MAX_INGREDIENTS - 1).fill("salt,pepper"), longest];
  const { recipes } = await request(db(), ingredients, async url => {
    assert.equal(url.searchParams.get("ingredients"), longest);
    return response([using(longest)]);
  });
  assertWireIndexes(recipes[0].matchedIngredientIndexesV1, ingredients.length);
  assert.deepEqual(recipes[0].matchedIngredientIndexesV1, [schema.index.maximum]);
  await assert.rejects(request(db(), [longest + "a"], () => assert.fail()), { code: "invalid-argument" });
  await assert.rejects(request(db(), [...ingredients, "apple"], () => assert.fail()), { code: "invalid-argument" });
});

test("an eligible Groq batch reserves once, then accepted keys drive one Spoonacular query", async () => {
  const store = db();
  const ingredients = ["lait entir", "sel, poivre", groqTypo, "potato"];
  const calls = [];
  const { recipes } = await request(store, ingredients, async url => {
    calls.push("spoonacular");
    assert.equal(url.searchParams.get("ingredients"), "whole milk,potato");
    return response([using("potatoes")]);
  }, {
    groqKey: () => groqSecret,
    groqTransport: async (url, options) => {
      calls.push("groq");
      assert.equal(new URL(url).origin, "https://api.groq.com");
      assert.equal(options.headers.authorization, `Bearer ${groqSecret}`);
      const input = JSON.parse(JSON.parse(options.body).messages[1].content);
      assert.deepEqual(input, [{ index: 2, name: groqTypo, candidateKeys: ["potato"] }]);
      assert.equal(store.normalizationBudgets.get("project").count, 1);
      return groqResponse([{ index: 2, ingredientKey: "potato" }]);
    },
  });
  assert.deepEqual(calls, ["groq", "spoonacular"]);
  assert.deepEqual(store.counters, { recipe: 1, groq: 1 });
  assert.deepEqual(recipes[0].matchedIngredientIndexesV1, [2, 3]);
});

test("legacy clients never read the Groq key or consume Groq budget", async () => {
  const store = db();
  let groqCalls = 0;
  let keyReads = 0;
  const recipes = await suggestRecipes(store, "alice", { ...data, ingredients: [groqTypo] },
    () => secret, async url => {
      assert.equal(url.searchParams.get("ingredients"), groqTypo);
      return response([]);
    }, undefined, undefined, {
      groqKey: () => { keyReads++; return groqSecret; },
      groqTransport: async () => { groqCalls++; return groqResponse([]); },
    });
  assert.deepEqual(recipes, { recipes: [] });
  assert.equal(keyReads, 0);
  assert.equal(groqCalls, 0);
  assert.deepEqual(store.counters, { recipe: 1, groq: 0 });
});

test("excludes unsafe candidates before spending Groq budget without shifting indexes", async () => {
  const { createIngredientNormalizer } = require("./ingredient-normalizer");
  const sensitive = "079 123 45 67";
  const lexicon = [
    { ingredientKey: "potato", searchName: "potato", aliases: ["pomme de terre"] },
    // Synthetic near match ensures this row would reach the proposer without the privacy rule.
    { ingredientKey: "rice", searchName: "rice", aliases: ["079 124 46 68"] },
  ];
  for (const ingredients of [[sensitive], [sensitive, groqTypo]]) {
    const store = db();
    const withSafeCandidate = ingredients.length === 2;
    const rows = [];
    const { recipes } = await request(store, ingredients, async url => {
      assert.equal(url.searchParams.get("ingredients"), withSafeCandidate ? sensitive + ",potato" : sensitive);
      return response([withSafeCandidate ? using(sensitive, "potato") : using(sensitive)]);
    }, {
      createNormalizer: proposer => createIngredientNormalizer({ proposer, lexicon }),
      groqKey: () => groqSecret,
      groqTransport: async (_, request) => {
        rows.push(...JSON.parse(JSON.parse(request.body).messages[1].content));
        return groqResponse([{ index: 1, ingredientKey: "potato" }]);
      },
    });
    assert.deepEqual(rows, withSafeCandidate ?
      [{ index: 1, name: ingredients[1], candidateKeys: ["potato"] }] : []);
    assert.equal(store.counters.groq, Number(withSafeCandidate));
    assert.deepEqual(recipes[0].matchedIngredientIndexesV1, withSafeCandidate ? [0, 1] : [0]);
  }
});

test("Groq remains optional for missing config, ineligible names and a tight callable budget", async () => {
  for (const [ingredients, groqKey, elapsed] of [
    [[groqTypo], undefined, 0],
    [[groqTypo], () => " ", 0],
    [[groqTypo], () => { throw Error("secret not available"); }, 0],
    [["apple", "creem", "zqxvf"], () => groqSecret, 0],
    [[groqTypo], () => groqSecret, CALLABLE_TIMEOUT_SECONDS * 1000 - 9999],
  ]) {
    const store = db();
    let now = 0;
    const collection = store.collection;
    store.collection = name => {
      now = elapsed;
      return collection(name);
    };
    let calls = 0;
    await request(store, ingredients, async url => {
      calls++;
      assert.equal(url.searchParams.get("ingredients"), ingredients.join(","));
      return response([]);
    }, { groqKey, now: () => now, groqTransport: () => assert.fail("Unexpected Groq call") });
    assert.equal(calls, 1);
    assert.deepEqual(store.counters, { recipe: 1, groq: 0 });
  }
});

test("Spoonacular quota rejection prevents Groq spending and keeps recovery metadata", async () => {
  const store = db();
  await request(store, ["apple"], async () => response([]));
  const never = () => assert.fail("Unexpected provider call");
  let keyReads = 0;
  await assert.rejects(request(store, [groqTypo], never, {
    groqKey: () => { keyReads++; return groqSecret; }, groqTransport: never,
  }),
    error => error.code === "resource-exhausted" && error.details.version === 1 &&
      error.details.reason === "cooldown" && error.details.retryAfterMillis > 0);
  assert.deepEqual(store.counters, { recipe: 2, groq: 0 });
  assert.equal(keyReads, 0);
});

test("refused, failed and invalid Groq attempts keep deterministic matches", async () => {
  for (const mode of ["refused", "storage", "429", "invalid", "late response", "late commit"]) {
    const store = db();
    let now = 0;
    if (mode === "refused") {
      const timestamp = Date.now();
      store.normalizationBudgets.set("project", {
        count: 1, lastAcceptedAt: timestamp, day: new Date(timestamp).toISOString().slice(0, 10),
      });
    } else if (mode === "storage") {
      store.beforeNormalizationCommit = () => { throw Error("storage failed"); };
    } else if (mode === "late commit") {
      store.beforeNormalizationCommit = () => { now = 2000; };
    }
    let calls = 0;
    const { recipes } = await request(store, [groqTypo, "lait entir"], async url => {
      assert.equal(url.searchParams.get("ingredients"), `${groqTypo},whole milk`);
      return response([using("potato", "whole milk")]);
    }, {
      groqKey: () => groqSecret, now: () => now,
      groqTransport: async () => {
        calls++;
        if (mode === "429") return { ok: false, status: 429 };
        if (mode === "late response") now = 2000;
        return groqResponse([{ index: 0, ingredientKey: mode === "invalid" ? "orange" : "potato" }]);
      },
    });
    assert.deepEqual(recipes[0].matchedIngredientIndexesV1, [1]);
    assert.deepEqual(store.counters, { recipe: 1, groq: 1 });
    assert.equal(calls, ["429", "invalid", "late response"].includes(mode) ? 1 : 0);
    assert.equal(store.normalizationBudgets.size, mode === "refused" ? 1 : mode === "storage" ? 0 : 2);
  }
});

test("a late Groq reservation stays charged and cannot delay or dispatch after the deadline", { timeout: 1000 }, async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const store = db();
  const reserving = Promise.withResolvers();
  const commit = Promise.withResolvers();
  store.beforeNormalizationCommit = () => {
    reserving.resolve();
    return commit.promise;
  };
  let groqCalls = 0;
  const pending = request(store, [groqTypo], async url => {
    assert.equal(url.searchParams.get("ingredients"), groqTypo);
    return response([]);
  }, {
    groqKey: () => groqSecret,
    groqTransport: async () => { groqCalls++; return groqResponse([]); },
  });
  await reserving.promise;
  t.mock.timers.tick(2000);
  assert.deepEqual(await pending, { recipes: [] });
  commit.resolve();
  await new Promise(setImmediate);
  assert.equal(groqCalls, 0);
  assert.equal(store.normalizationBudgets.get("project").count, 1);
});

test("Groq HTTP stops at 1.5 seconds and the callable still searches", { timeout: 1000 }, async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const dispatched = Promise.withResolvers();
  const store = db();
  const pending = request(store, [groqTypo], async url => {
    assert.equal(url.searchParams.get("ingredients"), groqTypo);
    return response([]);
  }, {
    groqKey: () => groqSecret,
    groqTransport: (_, { signal }) => {
      dispatched.resolve(signal);
      return new Promise(() => {});
    },
  });
  const signal = await dispatched.promise;
  t.mock.timers.tick(1499);
  assert.equal(signal.aborted, false);
  t.mock.timers.tick(1);
  assert.deepEqual(await pending, { recipes: [] });
  assert.equal(signal.aborted, true);
  assert.equal(store.normalizationBudgets.get("project").count, 1);
});

test("Spoonacular keeps its full eight-second HTTP window after a slow Groq reservation", { timeout: 1000 }, async t => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const store = db();
  const reserving = Promise.withResolvers();
  const commit = Promise.withResolvers();
  const groqDispatch = Promise.withResolvers();
  const spoonDispatch = Promise.withResolvers();
  store.beforeNormalizationCommit = () => {
    reserving.resolve();
    return commit.promise;
  };
  let now = 0;
  const pending = request(store, [groqTypo], (_, { signal }) => {
    spoonDispatch.resolve(signal);
    return new Promise(() => {});
  }, {
    groqKey: () => groqSecret,
    groqTransport: (_, { signal }) => {
      groqDispatch.resolve(signal);
      return new Promise(() => {});
    },
    now: () => now,
  });
  await reserving.promise;
  now = 1200;
  t.mock.timers.tick(now);
  commit.resolve();
  const groqSignal = await groqDispatch.promise;
  now = 2000;
  t.mock.timers.tick(800);
  assert.equal(groqSignal.aborted, true);
  const spoonSignal = await spoonDispatch.promise;
  t.mock.timers.tick(7999);
  assert.equal(spoonSignal.aborted, false);
  t.mock.timers.tick(1);
  await assert.rejects(pending, error => error.code === "deadline-exceeded" &&
    error.details.reason === "timeout" && error.details.retryAfterMillis > 0);
  assert.equal(spoonSignal.aborted, true);
});

test("an exhausted callable budget stops provider dispatch and returns the typed timeout", async () => {
  const store = db();
  let now = 0;
  const never = () => assert.fail("Expired call must not reach a provider");
  await assert.rejects(request(store, ["apple"], never, {
    now: () => now,
    createNormalizer: () => ({ normalizeBatch: async () => {
      now = CALLABLE_TIMEOUT_SECONDS * 1000;
      return [];
    } }),
  }), error => error.code === "deadline-exceeded" && error.details.reason === "timeout");
});

test("client cancellation aborts an in-flight Groq attempt without starting Spoonacular", { timeout: 1000 }, async () => {
  const controller = new AbortController();
  const dispatched = Promise.withResolvers();
  let calls = 0;
  const pending = request(db(), [groqTypo], async () => { calls++; return response([]); }, {
    signal: controller.signal,
    groqKey: () => groqSecret,
    groqTransport: (_, { signal }) => {
      dispatched.resolve(signal);
      return new Promise(() => {});
    },
  });
  const signal = await dispatched.promise;
  const reason = new Error("client closed");
  controller.abort(reason);
  await assert.rejects(pending, error => error === reason);
  assert.equal(signal.aborted, true);
  assert.equal(calls, 0);
});

test("the callable passes the disconnect signal and requires explicit Groq server opt-in", async t => {
  const { suggestRecipes: callable } = require("./index");
  const recipes = require("./recipes");
  const stop = new AbortController();
  const previousKey = process.env.GROQ_INGREDIENT_NORMALIZATION_API_KEY;
  const previousFlag = process.env.GROQ_FREE_INGREDIENT_NORMALIZATION_ENABLED;
  t.after(() => {
    for (const [key, value] of [["GROQ_INGREDIENT_NORMALIZATION_API_KEY", previousKey],
      ["GROQ_FREE_INGREDIENT_NORMALIZATION_ENABLED", previousFlag]]) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
    const { deleteApp, getApps } = require("firebase-admin/app");
    return Promise.all(getApps().map(deleteApp));
  });
  const keys = [];
  t.mock.method(recipes, "suggestRecipes", async (_, uid, payload, key, transport, timeout, diagnostic, options) => {
    assert.equal(uid, "alice");
    assert.equal(payload, data);
    assert.equal(options.signal, stop.signal);
    keys.push(options.groqKey());
    return { recipes: [] };
  });
  process.env.GROQ_INGREDIENT_NORMALIZATION_API_KEY = groqSecret;
  delete process.env.GROQ_FREE_INGREDIENT_NORMALIZATION_ENABLED;
  const req = { auth: { uid: "alice" }, data };
  const reply = { signal: stop.signal };
  assert.deepEqual(await callable.run(req, reply), { recipes: [] });
  process.env.GROQ_FREE_INGREDIENT_NORMALIZATION_ENABLED = "true";
  await callable.run(req, reply);
  assert.deepEqual(keys, [undefined, groqSecret]);
  assert.equal(callable.__endpoint.timeoutSeconds, CALLABLE_TIMEOUT_SECONDS);
});
