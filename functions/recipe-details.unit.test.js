// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { test } = require("node:test");
const assert = require("node:assert/strict");
const { getRecipeDetails, mapDetails, recipeId, httpsUrl } = require("./recipe-details");
const { reserveRecipeDetail, detailBudgetRefs, DETAIL_POLICY } = require("./recipe-detail-budget");
const data = { householdId: "home", recipeId: "12" };
const recipe = { id: 12, title: "Soup", image: "https://example.org/image.jpg", sourceUrl: "https://example.org/recipe",
  extendedIngredients: [{ name: "Rice", amount: 2, unit: "cups", original: "2 cups rice" }],
  analyzedInstructions: [{ name: "Sauce", steps: [{ number: 2, step: "Mix" }, { number: 1, step: "Rest" }] }] };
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
test("missing and malformed optional data preserve usable content and explicit absence", () => {
  const absent = mapDetails({ id: 12, title: "Soup" }, "12");
  assert.deepEqual(absent.ingredients, []); assert.deepEqual(absent.sections, []);
  assert.equal(absent.imageUrl, null); assert.equal(absent.sourceUrl, null); assert.equal(absent.instructionText, null);
  const partial = mapDetails({ ...recipe, image: "file:///secret", sourceUrl: "javascript:alert(1)",
    extendedIngredients: [null, { name: "Rice" }, { name: "Salt", amount: -1, unit: null }],
    analyzedInstructions: [null, { name: "Sauce", steps: [{ step: "" }, { number: 5, step: "Mix" }] },
      { name: "Rice", steps: [{ number: 1, step: "Boil" }] }] }, "12");
  assert.equal(partial.partial, true); assert.equal(partial.imageUrl, null); assert.equal(partial.sourceUrl, null);
  assert.deepEqual(partial.ingredients.map(i => i.amount), [null, null]);
  assert.deepEqual(partial.sections.map(s => s.name), ["Sauce", "Rice"]);
  assert.equal(partial.sections[0].steps[0].number, 5);
  assert.equal(mapDetails({ id: 12, title: "Soup", instructions: "<ol><li>Mix</li></ol>" }, "12").instructionText, "<ol><li>Mix</li></ol>");
  assert.deepEqual(mapDetails({ ...recipe, extendedIngredients: "bad", analyzedInstructions: {} }, "12").sections, []);
});
test("strict required identity and title, canonical safe IDs and safe source URLs", () => {
  for (const id of [null, 1, "0", "01", "-1", "1.5", "1e3", "../12", " 12", "9007199254740992"]) assert.equal(recipeId(id), false);
  for (const id of ["1", "12", "9007199254740991"]) assert.equal(recipeId(id), true);
  for (const url of [null, "", "https://", "javascript:alert(1)", "file:///a", "content://a", "intent://a", "http://a", "https://user:pass@example.org"]) assert.equal(httpsUrl(url), null);
  for (const row of [null, {}, { ...recipe, id: 13 }, { ...recipe, title: " " }, { ...recipe, title: "x".repeat(201) }]) assert.throws(() => mapDetails(row, "12"), { code: "data-loss" });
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


test("optional bounds cap total steps while preserving original numbers and order", () => {
  const steps = Array.from({length:250}, (_,i)=>({number:i+1,step:"Step "+i}));
  const mapped=mapDetails({...recipe,analyzedInstructions:[{name:"One",steps},{name:"Two",steps:[{number:1,step:"Overflow"}]}]},"12");
  assert.equal(mapped.partial,true); assert.equal(mapped.sections.length,1);
  assert.equal(mapped.sections[0].steps.length,250); assert.equal(mapped.sections[0].steps[249].text,"Step 249");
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
