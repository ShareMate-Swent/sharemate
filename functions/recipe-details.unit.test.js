// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { getRecipeDetails, recipeId } = require("./recipe-details");
const { reserveRecipeDetail, detailBudgetRefs, DETAIL_POLICY } = require("./recipe-detail-budget");
const data = { householdId: "home", recipeId: "12" };
const suggestion = { title: "Soup", ingredients: [{ name: "Rice", ownedIndex: 0 }], createdBy: "alice" };
const generated = { ingredients: [{ index: 0, amount: 2, unit: "cups" }], steps: ["Mix", "Rest"] };
const recipePath = "households/home/generatedRecipes/12";
function store(members = ["alice"], initial = suggestion) {
  const values = new Map(); let queue = Promise.resolve();
  const homes = new Map([["households/home", { memberIds: members }]]);
  if (initial) values.set(recipePath, initial);
  const reads = [];
  const snapshot = path => ({
    exists: values.has(path) || homes.has(path),
    data: () => values.get(path) ?? homes.get(path),
  });
  const collection = name => ({ doc: id => {
    const path = name + "/" + id;
    return { path, get: async () => { reads.push(path); return snapshot(path); },
      collection: child => collection(path + "/" + child) };
  } });
  return { values, homes, reads, collection,
    runTransaction(run) {
      const next = queue.then(async () => {
        const writes = [];
        const result = await run({ get: async ref => snapshot(ref.path),
          update: (ref, value) => writes.push([ref.path, { ...values.get(ref.path), ...value }]),
          set: (ref, value) => writes.push([ref.path, value]) });
        writes.forEach(([path, value]) => values.set(path, value)); return result;
      }); queue = next.catch(() => {}); return next;
    } };
}
const response = (row = generated, status = 200) => ({
  status, ok: status === 200,
  text: async () => JSON.stringify({
    candidates: [{ finishReason: "STOP", content: { parts: [{ text: JSON.stringify(row) }] } }],
  }),
});
const call = (db, transport, payload = data, uid = "alice", key = () => "test-only-key") => getRecipeDetails(db, uid, payload, key, transport, 100);

test("generates with structured JSON, persists details and reopens without a key or quota", async () => {
  const db = store(["alice"], { ...suggestion, steps: [] });
  let calls = 0;
  const result = await call(db, async (url, options) => {
    calls++;
    assert.equal(url.origin, "https://generativelanguage.googleapis.com");
    assert.match(url.pathname, /^\/v1beta\/models\/gemini-[^/]+:generateContent$/);
    assert.equal(url.search, "");
    assert.equal(options.method, "POST");
    assert.equal(options.headers["x-goog-api-key"], "test-only-key");
    assert.equal(options.redirect, "error");
    const request = JSON.parse(options.body);
    assert.equal(request.generationConfig.responseMimeType, "application/json");
    assert.deepEqual(request.generationConfig.responseSchema.required, ["ingredients", "steps"]);
    // Gemini rejects bounded nested arrays as "too many states for serving".
    assert.doesNotMatch(JSON.stringify(request.generationConfig.responseSchema), /"(min|max)(Items|imum)"/);
    assert.deepEqual(JSON.parse(request.contents[0].parts[0].text), {
      title: "Soup", ingredients: [{ index: 0, name: "Rice" }],
    });
    return response({ ...generated, title: "Ignore this title", sourceUrl: "https://example.org" });
  });
  assert.deepEqual(result, {
    id: "12", title: "Soup", imageUrl: null, sourceUrl: null, instructionText: null, partial: false,
    ingredients: [{ name: "Rice", amount: 2, unit: "cups", original: null }],
    sections: [{ name: null, steps: [{ number: 1, text: "Mix" }, { number: 2, text: "Rest" }] }],
  });
  assert.deepEqual(db.values.get(recipePath), { ...suggestion, detailIngredients: result.ingredients, steps: generated.steps });
  assert.deepEqual(await call(db, () => assert.fail("No HTTP on cache hit"), data, "alice",
    () => assert.fail("No key on cache hit")), result);
  assert.equal(calls, 1);
  for (const ref of detailBudgetRefs(db, "alice")) assert.equal(db.values.get(ref.path).count, 1);
});

test("missing recipes and IDs scoped to another household never reserve or call Gemini", async () => {
  const db = store();
  db.homes.set("households/other", { memberIds: ["alice"] });
  for (const payload of [{ ...data, householdId: "other" }, { ...data, recipeId: "13" }]) {
    await assert.rejects(call(db, () => assert.fail("No HTTP"), payload), { code: "not-found" });
  }
  db.reads.length = 0;
  await assert.rejects(call(db, () => assert.fail("No HTTP"), data, "bob"), { code: "permission-denied" });
  assert.deepEqual(db.reads, ["households/home"]);
  assert.equal(db.values.size, 1);
});

test("a legacy preview ID returns the existing recovery reason before checking the key or quota", async () => {
  const db = store();
  const payload = { ...data, recipeId: "847261" };
  const noCall = () => assert.fail("Missing recipe must not access Gemini or its key");
  await assert.rejects(call(db, noCall, payload, "alice", noCall), {
    code: "not-found",
    details: { version: 1, reason: "not_found" },
  });
  assert.deepEqual(db.reads, ["households/home", "households/home/generatedRecipes/847261"]);
  for (const ref of detailBudgetRefs(db, "alice")) assert.equal(db.values.has(ref.path), false);
});

test("partial model output is returned without caching", async () => {
  const db = store();
  const partial = await call(db, async () => response({ ...generated, steps: ["Mix", " "] }));
  assert.equal(partial.partial, true);
  assert.deepEqual(partial.sections[0].steps, [{ number: 1, text: "Mix" }]);
  assert.deepEqual(db.values.get(recipePath), suggestion);
});

test("links reordered measurements to the stored ingredient names and order", async () => {
  const input = { ...suggestion, ingredients: [{ name: "Rice" }, { name: "Salt" }] };
  const db = store(["alice"], input);
  const row = { ...generated, ingredients: [
    { index: 1, name: "Pasta", amount: null, unit: null },
    { index: 0, amount: 2, unit: "cups" },
  ] };
  const result = await call(db, async () => response(row));
  assert.equal(result.partial, false);
  assert.deepEqual(result.ingredients, [
    { name: "Rice", amount: 2, unit: "cups", original: null },
    { name: "Salt", amount: null, unit: null, original: null },
  ]);
  assert.deepEqual(db.values.get(recipePath).detailIngredients, result.ingredients);
});

test("rejects substituted, missing, duplicate or out-of-range ingredient rows without caching", async () => {
  const [rice] = generated.ingredients;
  const salt = { index: 1, amount: null, unit: null };
  const input = { ...suggestion, ingredients: [{ name: "Rice" }, { name: "Salt" }] };
  for (const ingredients of [
    [{ name: "Pasta", amount: 2, unit: "cups" }, salt],
    [rice],
    [rice, rice],
    [rice, { ...salt, index: 2 }],
  ]) {
    const db = store(["alice"], input);
    await assert.rejects(call(db, async () => response({ ...generated, ingredients })), { code: "data-loss" });
    assert.deepEqual(db.values.get(recipePath), input);
  }
});

test("replaces cached details whose ingredient names do not match the suggestion", async () => {
  const db = store(["alice"], { ...suggestion,
    detailIngredients: [{ name: "Pasta", amount: 2, unit: "cups" }], steps: ["Boil pasta"] });
  const result = await call(db, async () => response());
  assert.equal(result.ingredients[0].name, "Rice");
  assert.deepEqual(db.values.get(recipePath).steps, generated.steps);
});

test("concurrent first opens return the same committed steps", async () => {
  const db = store(["alice", "bob"]);
  let release;
  const bothRequested = new Promise(resolve => { release = resolve; });
  let calls = 0;
  const transport = async () => {
    const request = ++calls;
    if (calls === 2) release();
    await bothRequested;
    return response({ ...generated, steps: ["Step " + request] });
  };
  const [first, second] = await Promise.all([
    getRecipeDetails(db, "alice", data, () => "key", transport),
    getRecipeDetails(db, "bob", data, () => "key", transport),
  ]);
  assert.equal(calls, 2);
  assert.deepEqual(first, second);
  assert.deepEqual(db.values.get(recipePath).steps, [first.sections[0].steps[0].text]);
});

test("revocation or deletion during generation denies complete and partial responses", async () => {
  for (const [change, code] of [
    [db => db.homes.set("households/home", { memberIds: [] }), "permission-denied"],
    [db => db.values.delete(recipePath), "not-found"],
  ]) {
    for (const steps of [generated.steps, ["Mix", " "]]) {
      const db = store();
      await assert.rejects(call(db, async () => { change(db); return response({ ...generated, steps }); }), { code });
      assert.equal(db.values.get(recipePath)?.steps, undefined);
    }
  }
});
test("invalid measurement metadata and steps produce partial, consecutively numbered details", async () => {
  const input = {
    ...suggestion,
    ingredients: [{ name: " Rice " }, { name: "Salt" }, { name: "Water" }, { name: "Pepper" }],
  };
  const db = store(["alice"], input);
  const modelOutput = {
    ingredients: [
      { index: 0 },
      { index: 1, amount: -1, unit: null },
      { index: 2, amount: 0, unit: "" },
      { index: 3, amount: null, unit: null },
    ],
    steps: [" ", " Mix ", null, "Rest"],
  };
  const partial = await call(db, async () => response(modelOutput));
  assert.equal(partial.partial, true);
  assert.deepEqual(partial.ingredients, [
    { name: "Rice", amount: null, unit: null, original: null },
    { name: "Salt", amount: null, unit: null, original: null },
    { name: "Water", amount: 0, unit: null, original: null },
    { name: "Pepper", amount: null, unit: null, original: null },
  ]);
  assert.deepEqual(partial.sections, [
    { name: null, steps: [{ number: 1, text: "Mix" }, { number: 2, text: "Rest" }] },
  ]);
  assert.deepEqual(db.values.get(recipePath), input);
});

test("canonical numeric IDs include legacy and generated recipes", () => {
  for (const id of [null, 1, "0", "01", "-1", "1.5", "1e3", "../12", " 12", "9007199254740992"]) assert.equal(recipeId(id), false);
  for (const id of ["1", "12", "9007199254740991"]) assert.equal(recipeId(id), true);
});

test("missing or unusable generated detail arrays fail without caching", async () => {
  for (const output of [null, {}, { ...generated, ingredients: "invalid" },
    { ...generated, ingredients: [null] }, { ...generated, steps: [] },
    { ...generated, steps: ["x".repeat(10001)] }]) {
    const db = store();
    await assert.rejects(call(db, async () => response(output)), { code: "data-loss" });
    assert.deepEqual(db.values.get(recipePath), suggestion);
  }
});

test("cached details keep null metadata and normalize stored integer amounts", async () => {
  const db = store(["alice"], {
    ...suggestion,
    title: " Soup ",
    ingredients: [{ name: "Rice" }, { name: "Salt" }],
    detailIngredients: [{ name: "Rice", amount: 2n, unit: "cups" }, { name: "Salt", amount: null, unit: null }],
    steps: generated.steps,
  });
  const noCall = () => assert.fail("Cached details must not access Gemini or its key");
  const details = await call(db, noCall, data, "alice", noCall);
  assert.equal(details.title, "Soup");
  assert.equal(details.partial, false);
  assert.deepEqual(details.ingredients, [
    { name: "Rice", amount: 2, unit: "cups", original: null },
    { name: "Salt", amount: null, unit: null, original: null },
  ]);
  assert.equal(db.values.size, 1);
  for (const title of [" ", "x".repeat(201)]) {
    db.values.set(recipePath, { ...db.values.get(recipePath), title });
    await assert.rejects(call(db, noCall, data, "alice", noCall), { code: "data-loss" });
  }
});
test("invalid input, authentication, access and unconfigured key never reserve or call provider", async () => {
  const never = () => assert.fail("No HTTP expected");
  for (const [uid, members, payload, key, code] of [
    [null, ["alice"], data, () => "key", "unauthenticated"],
    ["alice", ["bob"], data, () => "key", "permission-denied"],
    ["alice", ["alice"], { ...data, householdId: "../home" }, () => "key", "invalid-argument"],
    ["alice", ["alice"], { ...data, recipeId: "01" }, () => "key", "invalid-argument"],
    ["alice", ["alice"], { ...data, extra: true }, () => "key", "invalid-argument"],
    ["alice", ["alice"], data, () => "", "failed-precondition"],
    ["alice", ["alice"], data, () => { throw Error("secret"); }, "failed-precondition"],
  ]) {
    const db = store(members); await assert.rejects(call(db, never, payload, uid, key), { code }); assert.equal(db.values.size, 1);
  }
  const broken = { collection: () => { throw Error("private diagnostic"); } };
  await assert.rejects(call(broken, never), e => e.code === "internal" && !JSON.stringify(e).includes("private"));
});
test("failures keep reservations, safe error codes, and cooldown rejection precedes HTTP", async () => {
  for (const [status, code] of [[404, "unavailable"], [429, "resource-exhausted"], [500, "unavailable"]]) {
    const db = store(); let calls = 0;
    const transport = async () => { calls++; return response({ private: "secret" }, status); };
    await assert.rejects(call(db, transport), e => e.code === code && !JSON.stringify(e).includes("secret"));
    await assert.rejects(call(db, transport), { code: "resource-exhausted" }); assert.equal(calls, 1);
    for (const ref of detailBudgetRefs(db, "alice")) assert.equal(db.values.get(ref.path).count, 1);
  }
  for (const text of ["not json", "é".repeat(300000), "{}", '{"candidates":[{"finishReason":"MAX_TOKENS"}]}']) {
    const db = store();
    await assert.rejects(call(db, async () => ({ ok: true, text: async () => text })), { code: "data-loss" });
    assert.deepEqual(db.values.get(recipePath), suggestion);
  }
  await assert.rejects(call(store(), async () => { throw Error("secret"); }), e => e.code === "unavailable" && !JSON.stringify(e).includes("secret"));
});
test("timeout covers HTTP and body; storage failure never calls provider", async () => {
  for (const body of [false, true]) {
    const db = store(); let signal;
    await assert.rejects(getRecipeDetails(db, "alice", data, () => "key", async (_, options) => {
      signal = options.signal; return body ? { ok: true, text: () => new Promise(() => {}) } : new Promise(() => {});
    }, 5), { code: "deadline-exceeded" }); assert.equal(signal.aborted, true);
    assert.equal(db.values.get(detailBudgetRefs(db, "alice")[0].path).count, 1);
  }
  const db = store(); db.runTransaction = async () => { throw Error("secret"); };
  await assert.rejects(call(db, () => assert.fail("No HTTP")), e => e.code === "internal" && !JSON.stringify(e).includes("secret"));
});
test("approved policy boundaries, cooldown, midnight, rollback and corrupt budgets", async () => {
  assert.deepEqual(DETAIL_POLICY, { userDaily: 20, projectDaily: 60, cooldownMillis: 2000 });
  const start = Date.parse("2030-01-01T12:00:00Z"); const db = store();
  await reserveRecipeDetail(db, "alice", () => start);
  await assert.rejects(reserveRecipeDetail(db, "alice", () => start + 1999), { code: "resource-exhausted" });
  for (let n = 1; n < 20; n++) await reserveRecipeDetail(db, "alice", () => start + n * 2000);
  await assert.rejects(reserveRecipeDetail(db, "alice", () => start + 40000), { code: "resource-exhausted" });
  await reserveRecipeDetail(db, "alice", () => start + 86400000);
  assert.equal(db.values.get(detailBudgetRefs(db, "alice")[0].path).count, 1);
  const midnight = store(); const before = Date.parse("2030-01-01T23:59:59Z");
  await reserveRecipeDetail(midnight, "alice", () => before);
  await assert.rejects(reserveRecipeDetail(midnight, "alice", () => before + 1000), { code: "resource-exhausted" });
  await reserveRecipeDetail(midnight, "alice", () => before + 2000);
  await assert.rejects(reserveRecipeDetail(midnight, "bob", () => before), { code: "resource-exhausted" });
  const corrupt = store(); corrupt.values.set(detailBudgetRefs(corrupt, "alice")[0].path, { count: -1 });
  await assert.rejects(reserveRecipeDetail(corrupt, "alice", () => start), { code: "internal" });
  await assert.rejects(reserveRecipeDetail(store(), "alice", () => NaN), { code: "internal" });
});
test("concurrent reservations cannot bypass user cooldown or global daily ceiling", async () => {
  const db = store(); const now = () => Date.parse("2030-01-01T12:00:00Z");
  const same = await Promise.allSettled(Array.from({ length: 10 }, () => reserveRecipeDetail(db, "alice", now)));
  assert.equal(same.filter(r => r.status === "fulfilled").length, 1);
  const many = await Promise.allSettled(Array.from({ length: 70 }, (_, i) => reserveRecipeDetail(db, "user" + i, now)));
  assert.equal(many.filter(r => r.status === "fulfilled").length, 59);
  assert.equal(db.values.get(detailBudgetRefs(db, "alice")[1].path).count, 60);
});


test("steps at the cap are complete; overflow is partial and stays out of the cache", async () => {
  const limit = 250;
  for (const count of [limit - 1, limit, limit + 1]) {
    const db = store();
    const steps = Array.from({ length: count }, (_, i) => "Step " + i);
    const details = await call(db, async () => response({ ...generated, steps }));
    const accepted = Math.min(count, limit);
    assert.equal(details.partial, count > limit);
    assert.equal(details.sections.length, 1);
    assert.equal(details.sections[0].steps.length, accepted);
    assert.deepEqual(details.sections[0].steps.at(-1), { number: accepted, text: "Step " + (accepted - 1) });
    assert.deepEqual(db.values.get(recipePath).steps, count <= limit ? steps : undefined);
  }
});

test("accepts stored ingredients through the measurement cap and rejects overflow before generation", async () => {
  const limit = 250;
  const input = {
    ...suggestion,
    ingredients: Array.from({ length: limit + 1 }, (_, index) => ({ name: `Ingredient ${index}` })),
  };
  for (const count of [limit - 1, limit]) {
    const ingredients = input.ingredients.slice(0, count);
    const db = store(["alice"], { ...input, ingredients });
    const measurements = ingredients.map((_, index) => ({ index, amount: null, unit: null }));
    const details = await call(db, async () => response({ ...generated, ingredients: measurements }));
    assert.equal(details.partial, false);
    assert.deepEqual(details.ingredients.map(item => item.name), ingredients.map(item => item.name));
    assert.deepEqual(db.values.get(recipePath).detailIngredients, details.ingredients);
  }

  const db = store(["alice"], input);
  const noCall = () => assert.fail("Oversized suggestions must not access Gemini or its key");
  await assert.rejects(call(db, noCall, data, "alice", noCall), { code: "data-loss" });
  assert.equal(db.values.size, 1);
  assert.deepEqual(db.values.get(recipePath), input);
});


test("production BigInt counter reads preserve exact quota enforcement and reject coercion", async () => {
  const now=Date.parse("2030-01-01T12:00:00Z"); const db=store();
  const [user,project]=detailBudgetRefs(db,"alice");
  for (const ref of [user,project]) db.values.set(ref.path,{day:"2030-01-01",count:1n,lastAcceptedAt:BigInt(now-2000)});
  await reserveRecipeDetail(db,"alice",()=>now);
  assert.equal(db.values.get(user.path).count,2); assert.equal(db.values.get(project.path).count,2);
  for (const invalid of ["1",9007199254740992n,-1n]) {
    db.values.set(user.path,{day:"2030-01-01",count:invalid,lastAcceptedAt:BigInt(now)});
    await assert.rejects(reserveRecipeDetail(db,"alice",()=>now+2000),{code:"internal"});
  }
  db.values.set(user.path,{day:"2030-01-01",count:1n,lastAcceptedAt:9007199254740992n});
  await assert.rejects(reserveRecipeDetail(db,"alice",()=>now+2000),{code:"internal"});
});
