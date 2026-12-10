// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { addAbortListener } = require("node:events");
const { recipeError, safeRecipeError, withRecipeCooldown } = require("./recipe-errors");
const { MAX_INGREDIENTS, MAX_INGREDIENT_NAME_LENGTH } = require("./ingredient-limits");
const { isId } = require("./finance-common");
const { reserveRecipeRequest } = require("./recipe-rate-limit");
const { createGroqProposer } = require("./ingredient-groq");
const { reserveNormalizationAttempt } = require("./ingredient-normalization-budget");
const ingredientNormalizer = require("./ingredient-normalizer");
const RESULT_LIMIT = 10;
const MISSING_NAME_REASONS = Object.freeze({ NOT_LIST: "not-list", COUNT_MISMATCH: "count-mismatch", INVALID_NAME: "invalid-name" });
const USED_INGREDIENT_REASONS = Object.freeze({
  NOT_LIST: "used-not-list",
  COUNT_MISMATCH: "used-count-mismatch",
  INVALID_NAME: "used-invalid-name",
});
const USED_INGREDIENTS = "usedIngredients";
const INGREDIENT_NAME = "name";
const PARAM_NUMBER = "number";
const PARAM_RANKING = "ranking";
const RANKING_MINIMIZE_MISSING = "2";
// Shared ceiling for recipe titles and missing-ingredient names in the application contract.
const MAX_RECIPE_TEXT_LENGTH = 200;
const CALLABLE_TIMEOUT_SECONDS = 15;
const TIMEOUT_MILLIS = 8000;
const GROQ_TIMEOUT_MILLIS = 2000;
const PROVIDER_CONTROL_CHARACTERS = /\p{Cc}/u;

/** Cosmetic metadata degrades one card only; diagnostics contain no provider text. */
function missingNames(row, diagnostic) {
  const names = Array.isArray(row.missedIngredients) ? row.missedIngredients.map(trimmedIngredientName) : undefined;
  let reason;
  if (!names) reason = MISSING_NAME_REASONS.NOT_LIST;
  else if (names.length !== row.missedIngredientCount) reason = MISSING_NAME_REASONS.COUNT_MISMATCH;
  else if (names.some(name => !name || name.length > MAX_RECIPE_TEXT_LENGTH)) reason = MISSING_NAME_REASONS.INVALID_NAME;
  if (reason) {
    diagnostic(String(row.id), reason);
    return undefined;
  }
  return names;
}

/** Missing usage is unknown; malformed usage only disables priority for this recipe. */
function usedIngredients(row, diagnostic) {
  if (!Object.hasOwn(row, USED_INGREDIENTS)) return undefined;
  const entries = row[USED_INGREDIENTS];
  const names = Array.isArray(entries) ? entries.map(entry => {
    const name = entry?.[INGREDIENT_NAME];
    return typeof name === "string" && !PROVIDER_CONTROL_CHARACTERS.test(name) ? name.trim() : undefined;
  }) : undefined;
  let reason;
  if (!names) reason = USED_INGREDIENT_REASONS.NOT_LIST;
  else if (names.length !== row.usedIngredientCount) reason = USED_INGREDIENT_REASONS.COUNT_MISMATCH;
  else if (names.some(name => !name || name.length > MAX_RECIPE_TEXT_LENGTH)) reason = USED_INGREDIENT_REASONS.INVALID_NAME;
  else return names.map(name => ({ [INGREDIENT_NAME]: name }));
  diagnostic(String(row.id), reason);
  return undefined;
}

function trimmedIngredientName(item) {
  const name = item?.[INGREDIENT_NAME];
  return typeof name === "string" ? name.trim() : undefined;
}

// Apply the same whole-name comparison as Android's legacy expiry matcher.
function normalizedName(name) {
  return name.normalize("NFKC").replace(/[\p{Z}\s]+/gu, " ").trim().toLowerCase();
}

function queryPlan(items, decisions) {
  const resolved = new Map(decisions.filter(decision => decision.status === "resolved")
    .map(decision => [decision.index, decision]));
  const terms = [...new Set(items.map(({ index, name }) => resolved.get(index)?.searchName ?? name))];
  return {
    terms,
    match(used) {
      if (!used?.length) return [];
      const names = new Set(used.map(({ name }) => normalizedName(name)));
      const keys = new Set(used.map(({ name }) => ingredientNormalizer.exactIngredientKey(name)));
      return items.filter(({ index, name }) => {
        const decision = resolved.get(index);
        return decision ? keys.has(decision.ingredientKey) : names.has(normalizedName(name));
      }).map(({ index }) => index);
    },
  };
}

function decodeRecipes(rows, diagnostic, match) {
  if (!Array.isArray(rows) || rows.length > RESULT_LIMIT) throw new Error("Invalid recipes");
  const recipes = rows.map(row => {
    if (!row || !Number.isSafeInteger(row.id) || row.id <= 0 ||
        typeof row.title !== "string" || !row.title.trim() || row.title.length > MAX_RECIPE_TEXT_LENGTH ||
        ![row.usedIngredientCount, row.missedIngredientCount].every(n =>
          Number.isInteger(n) && n >= 0 && n <= 2147483647)) throw new Error("Invalid recipe");
    const imageUrl = row.image ?? null;
    if (imageUrl !== null && (typeof imageUrl !== "string" || imageUrl.length > 2048 ||
        new URL(imageUrl).protocol !== "https:")) throw new Error("Invalid image");
    const missing = missingNames(row, diagnostic);
    const used = usedIngredients(row, diagnostic);
    return { id: String(row.id), title: row.title, imageUrl,
      matchingIngredientCount: row.usedIngredientCount, missingIngredientCount: row.missedIngredientCount,
      ...(missing === undefined ? {} : { missingIngredients: missing }),
      ...(used === undefined ? {} : { [USED_INGREDIENTS]: used }),
      matchedIngredientIndexesV1: match(used) };
  });
  if (new Set(recipes.map(row => row.id)).size !== recipes.length) throw new Error("Duplicate recipes");
  return { recipes };
}

async function untilAbort(signal, operation) {
  if (!signal) return operation();
  signal.throwIfAborted();
  let listener;
  const aborted = new Promise((_, reject) => {
    listener = addAbortListener(signal, () => reject(signal.reason));
  });
  try {
    return await Promise.race([aborted, Promise.resolve().then(() => {
      signal.throwIfAborted();
      return operation();
    })]);
  } finally {
    listener[Symbol.dispose]();
  }
}

async function withinTimeout(signal, timeoutMillis, error, operation) {
  const controller = new AbortController();
  const bounded = signal ? AbortSignal.any([signal, controller.signal]) : controller.signal;
  const timer = setTimeout(() => controller.abort(error), timeoutMillis);
  try {
    return await untilAbort(bounded, () => operation(bounded));
  } finally {
    clearTimeout(timer);
  }
}

/** A slow budget commit may still count, but it can never trigger late HTTP. */
function groqProposer(db, uid, { groqKey, groqTransport, deadline, now }) {
  let key;
  try {
    key = groqKey?.();
  } catch {
    return null;
  }
  if (typeof key !== "string" || !key.trim()) return null;
  const propose = createGroqProposer({ key, transport: groqTransport });
  return async (items, { signal }) => {
    const started = now();
    if (deadline - started < GROQ_TIMEOUT_MILLIS + TIMEOUT_MILLIS) return [];
    const expires = started + GROQ_TIMEOUT_MILLIS;
    return withinTimeout(signal, GROQ_TIMEOUT_MILLIS, new Error("Normalization timed out"),
      async bounded => {
        const granted = await reserveNormalizationAttempt(db, uid, Date.now());
        if (!granted || bounded.aborted || now() >= expires) return [];
        const proposals = await propose(items, { signal: bounded });
        return now() < expires ? proposals : [];
      });
  };
}

function normalizerFor(proposer) {
  return proposer ? ingredientNormalizer.createIngredientNormalizer({ proposer }) : ingredientNormalizer;
}

/** HTTP transport is injectable; production always uses the fixed HTTPS provider endpoint. */
async function suggestRecipes(db, uid, data, key, transport = fetch, timeoutMillis = TIMEOUT_MILLIS,
  diagnostic = (id, reason) => console.warn({ recipeId: id, reason }),
  { signal, groqKey, groqTransport, createNormalizer = normalizerFor, now = () => performance.now() } = {}) {
  const deadline = now() + CALLABLE_TIMEOUT_SECONDS * 1000;
  signal?.throwIfAborted();
  if (!uid) throw recipeError("authentication");
  const requestFields = data && Object.keys(data).sort().join();
  const hasGroqDisclosure = requestFields === "groqDisclosureVersion,householdId,ingredients" &&
    data.groqDisclosureVersion === 1;
  if ((!hasGroqDisclosure && requestFields !== "householdId,ingredients") ||
      !isId(data.householdId) || !Array.isArray(data.ingredients) ||
      data.ingredients.length < 1 || data.ingredients.length > MAX_INGREDIENTS ||
      !data.ingredients.every(name => typeof name === "string" && name.trim().length > 0 &&
        name.length <= MAX_INGREDIENT_NAME_LENGTH && !/[\u0000-\u001f\u007f]/.test(name))) {
    throw recipeError("invalid_request");
  }
  let home;
  try {
    home = (await untilAbort(signal, () => db.collection("households").doc(data.householdId).get())).data();
  } catch (_) {
    signal?.throwIfAborted();
    throw recipeError("service", {}, "internal");
  }
  signal?.throwIfAborted();
  if (!Array.isArray(home?.memberIds) || !home.memberIds.includes(uid))
    throw recipeError("access");
  const items = data.ingredients.map((name, index) => ({ name, index }))
    .filter(({ name }) => !name.includes(","));
  if (items.length === 0) return { recipes: [] };
  let eligibleAt;
  try {
    const apiKey = key();
    if (typeof apiKey !== "string" || !apiKey.trim())
      throw recipeError("configuration");
    eligibleAt = await untilAbort(signal, () => reserveRecipeRequest(db, uid));
    let decisions;
    try {
      const proposer = hasGroqDisclosure
        ? groqProposer(db, uid, { groqKey, groqTransport, deadline, now }) : null;
      decisions = await untilAbort(signal, () => createNormalizer(proposer).normalizeBatch(items, { signal }));
    } catch {
      signal?.throwIfAborted();
      decisions = [];
    }
    signal?.throwIfAborted();
    const { terms, match } = queryPlan(items, decisions);
    const remaining = Math.min(timeoutMillis, TIMEOUT_MILLIS, deadline - now());
    if (remaining <= 0) throw recipeError("timeout");
    const url = new URL("https://api.spoonacular.com/recipes/findByIngredients");
    url.searchParams.set("ingredients", terms.join(","));
    url.searchParams.set(PARAM_NUMBER, String(RESULT_LIMIT));
    // Rank the bounded provider result pool by missing ingredients before Android's stable sort.
    url.searchParams.set(PARAM_RANKING, RANKING_MINIMIZE_MISSING);
    return await withinTimeout(signal, remaining, recipeError("timeout"), async bounded => {
      const response = await transport(url, { headers: { "x-api-key": apiKey }, signal: bounded, redirect: "error" });
      bounded.throwIfAborted();
      if (response.status === 402 || response.status === 429)
        throw recipeError("provider_quota");
      if (!response.ok) throw recipeError("service", {}, "internal");
      const text = await response.text();
      bounded.throwIfAborted();
      if (text.length > 1000000) throw recipeError("malformed");
      try { return decodeRecipes(JSON.parse(text), diagnostic, match); } catch (_) { throw recipeError("malformed"); }
    });
  } catch (error) {
    signal?.throwIfAborted();
    const safe = safeRecipeError(error, "internal");
    throw withRecipeCooldown(safe, eligibleAt);
  }
}
module.exports = { suggestRecipes, CALLABLE_TIMEOUT_SECONDS, MAX_INGREDIENTS, MAX_INGREDIENT_NAME_LENGTH,
  MISSING_NAME_REASONS, PARAM_NUMBER, PARAM_RANKING, RANKING_MINIMIZE_MISSING };
