// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const crypto = require("node:crypto");
const { addAbortListener } = require("node:events");
const { recipeError, safeRecipeError, withRecipeCooldown } = require("./recipe-errors");
const { MAX_INGREDIENTS, MAX_INGREDIENT_NAME_LENGTH } = require("./ingredient-limits");
const { isId } = require("./finance-common");
const { reserveRecipeRequest } = require("./recipe-rate-limit");
const { requestGeminiRecipes, RESULT_LIMIT, LEGACY_RESULT_LIMIT } = require("./gemini-recipes");
const CALLABLE_TIMEOUT_SECONDS = 30;
const TIMEOUT_MILLIS = 22000;
const HOUSEHOLDS = "households";
/** Server-written recipes generated for a household; clients may only read them. */
const GENERATED_RECIPES = "generatedRecipes";
const GENERATED_RECIPE_FIELDS = Object.freeze({
  TITLE: "title", INGREDIENTS: "ingredients", NAME: "name", CREATED_AT: "createdAt", CREATED_BY: "createdBy",
});
// Use a distinct 16-digit range so older saved recipe ids remain unambiguous.
const RECIPE_ID_BASE = 1_000_000_000_000_000;
const RECIPE_ID_SPAN = 2 ** 48 - 1;
/** Request fields: `resultLimit` is optional so installed builds keep their 10-recipe contract. */
const REQUEST_FIELDS = Object.freeze({
  HOUSEHOLD_ID: "householdId", INGREDIENTS: "ingredients", RESULT_LIMIT: "resultLimit",
});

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

/** Server-computed fields: model counts are never trusted, indexes are range-checked. */
function toRecipe({ title, ingredients }, submitted) {
  const matched = new Set();
  const missing = [];
  for (const { name, ownedIndex } of ingredients) {
    if (ownedIndex === null || ownedIndex < 0 || ownedIndex >= submitted.length) missing.push(name);
    else matched.add(ownedIndex);
  }
  const indexes = [...matched].sort((a, b) => a - b);
  return {
    title, imageUrl: null,
    matchingIngredientCount: indexes.length, missingIngredientCount: missing.length,
    missingIngredients: missing,
    usedIngredients: indexes.map(index => ({ name: submitted[index].trim() })),
    matchedIngredientIndexesV1: indexes,
  };
}

/** Distinct random ids within one response, redrawn on a clash. */
function recipeIds(count) {
  const ids = new Set();
  while (ids.size < count) ids.add(String(RECIPE_ID_BASE + crypto.randomInt(0, RECIPE_ID_SPAN)));
  return [...ids];
}

/** True when `current` is the same, still existing household document and `uid` is a member. */
function isCurrentMember(current, first, uid) {
  const sameDocument = current.exists && first.createTime && current.createTime?.isEqual(first.createTime);
  const memberIds = current.data()?.memberIds;
  return Boolean(sameDocument) && Array.isArray(memberIds) && memberIds.includes(uid);
}

/**
 * Stores every returned recipe in one transaction so a failure never leaves a partial list. The
 * transaction re-reads the household, so a caller who left (or a household deleted or recreated)
 * while the provider ran gets `access` and nothing is written.
 */
async function storeRecipes(db, uid, home, generated, recipes) {
  // Loaded lazily, like the Admin SDK in index.js, to keep cold starts of other callables light.
  const { FieldValue } = require("firebase-admin/firestore");
  const collection = home.ref.collection(GENERATED_RECIPES);
  await db.runTransaction(async tx => {
    if (!isCurrentMember(await tx.get(home.ref), home, uid)) throw recipeError("access");
    generated.forEach(({ title, ingredients }, position) => tx.create(collection.doc(recipes[position].id), {
      [GENERATED_RECIPE_FIELDS.TITLE]: title,
      [GENERATED_RECIPE_FIELDS.INGREDIENTS]: ingredients.map(({ name }) => ({ [GENERATED_RECIPE_FIELDS.NAME]: name })),
      [GENERATED_RECIPE_FIELDS.CREATED_AT]: FieldValue.serverTimestamp(),
      [GENERATED_RECIPE_FIELDS.CREATED_BY]: uid,
    }));
  });
}

/** Orders by fewest missing (stable on ties), assigns ids and stores the recipes. */
async function finishRecipes(db, uid, home, data, generated, signal) {
  if (generated.length === 0) return { recipes: [] };
  const ordered = generated.map(recipe => ({ recipe, card: toRecipe(recipe, data.ingredients) }))
    .sort((a, b) => a.card.missingIngredientCount - b.card.missingIngredientCount);
  const ids = recipeIds(ordered.length);
  const recipes = ordered.map(({ card }, position) => ({ id: ids[position], ...card }));
  await untilAbort(signal, () => storeRecipes(db, uid, home, ordered.map(({ recipe }) => recipe), recipes));
  return { recipes };
}

function isValidIngredient(name) {
  return typeof name === "string" && name.trim().length > 0 &&
    name.length <= MAX_INGREDIENT_NAME_LENGTH && !/[\u0000-\u001f\u007f]/.test(name);
}

/** Exactly `householdId` and 1–50 ingredient names, plus an optional 1–15 `resultLimit`. */
function isValidRequest(data) {
  if (!data || typeof data !== "object" || Array.isArray(data)) return false;
  const allowed = Object.values(REQUEST_FIELDS);
  if (!Object.keys(data).every(field => allowed.includes(field))) return false;
  const ingredients = data[REQUEST_FIELDS.INGREDIENTS];
  const limit = data[REQUEST_FIELDS.RESULT_LIMIT];
  return isId(data[REQUEST_FIELDS.HOUSEHOLD_ID]) && Array.isArray(ingredients) &&
    ingredients.length >= 1 && ingredients.length <= MAX_INGREDIENTS && ingredients.every(isValidIngredient) &&
    (limit === undefined || (Number.isSafeInteger(limit) && limit >= 1 && limit <= RESULT_LIMIT));
}

/** HTTP transport is injectable; production always uses the fixed HTTPS provider endpoint. */
async function suggestRecipes(db, uid, data, key, transport = fetch, timeoutMillis = TIMEOUT_MILLIS,
  { signal, now = () => performance.now() } = {}) {
  const deadline = now() + CALLABLE_TIMEOUT_SECONDS * 1000;
  signal?.throwIfAborted();
  if (!uid) throw recipeError("authentication");
  if (!isValidRequest(data)) throw recipeError("invalid_request");
  let home;
  try {
    home = await untilAbort(signal, () => db.collection(HOUSEHOLDS).doc(data.householdId).get());
  } catch (_) {
    signal?.throwIfAborted();
    throw recipeError("service", {}, "internal");
  }
  signal?.throwIfAborted();
  const memberIds = home?.exists ? home.data()?.memberIds : undefined;
  if (!Array.isArray(memberIds) || !memberIds.includes(uid))
    throw recipeError("access");
  const ingredients = data.ingredients.map((name, index) => ({ index, name }));
  const limit = data[REQUEST_FIELDS.RESULT_LIMIT] ?? LEGACY_RESULT_LIMIT;
  let eligibleAt;
  try {
    const apiKey = key();
    if (typeof apiKey !== "string" || !apiKey.trim())
      throw recipeError("configuration");
    eligibleAt = await untilAbort(signal, () => reserveRecipeRequest(db, uid));
    signal?.throwIfAborted();
    const remaining = Math.min(timeoutMillis, TIMEOUT_MILLIS, deadline - now());
    if (remaining <= 0) throw recipeError("timeout");
    const generated = await withinTimeout(signal, remaining, recipeError("timeout"),
      bounded => requestGeminiRecipes({ key: apiKey, transport, ingredients, limit, signal: bounded }));
    return await finishRecipes(db, uid, home, data, generated, signal);
  } catch (error) {
    signal?.throwIfAborted();
    const safe = safeRecipeError(error, "internal");
    throw withRecipeCooldown(safe, eligibleAt);
  }
}
module.exports = { suggestRecipes, CALLABLE_TIMEOUT_SECONDS, TIMEOUT_MILLIS };
