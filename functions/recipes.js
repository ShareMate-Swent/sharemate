// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { HttpsError } = require("firebase-functions/v2/https");
const { isId } = require("./finance-common");
const { reserveRecipeRequest } = require("./recipe-rate-limit");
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
const MAX_INGREDIENTS = 50;
const TIMEOUT_MILLIS = 8000;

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
  const names = Array.isArray(entries) ? entries.map(trimmedIngredientName) : undefined;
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

function decodeRecipes(rows, diagnostic) {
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
      ...(used === undefined ? {} : { [USED_INGREDIENTS]: used }) };
  });
  if (new Set(recipes.map(row => row.id)).size !== recipes.length) throw new Error("Duplicate recipes");
  return { recipes };
}

/** HTTP transport is injectable; production always uses the fixed HTTPS provider endpoint. */
async function suggestRecipes(db, uid, data, key, transport = fetch, timeoutMillis = TIMEOUT_MILLIS,
  diagnostic = (id, reason) => console.warn({ recipeId: id, reason })) {
  if (!uid) throw new HttpsError("unauthenticated", "Sign in first.");
  if (!data || Object.keys(data).sort().join() !== "householdId,ingredients" ||
      !isId(data.householdId) || !Array.isArray(data.ingredients) ||
      data.ingredients.length < 1 || data.ingredients.length > MAX_INGREDIENTS ||
      !data.ingredients.every(name => typeof name === "string" && name.trim().length > 0 &&
        name.length <= 80 && !/[\u0000-\u001f\u007f]/.test(name))) {
    throw new HttpsError("invalid-argument", "Invalid recipe request.");
  }
  let home;
  try {
    home = (await db.collection("households").doc(data.householdId).get()).data();
  } catch (_) {
    throw new HttpsError("internal", "Unable to verify household access.");
  }
  if (!Array.isArray(home?.memberIds) || !home.memberIds.includes(uid))
    throw new HttpsError("permission-denied", "Household membership required.");
  const controller = new AbortController();
  let timer;
  try {
    const apiKey = key();
    if (typeof apiKey !== "string" || !apiKey.trim())
      throw new HttpsError("failed-precondition", "Recipe service is not configured.");
    await reserveRecipeRequest(db, uid);
    const url = new URL("https://api.spoonacular.com/recipes/findByIngredients");
    url.searchParams.set("ingredients", data.ingredients.join(","));
    url.searchParams.set(PARAM_NUMBER, String(RESULT_LIMIT));
    // Rank the bounded provider result pool by missing ingredients before Android's stable sort.
    url.searchParams.set(PARAM_RANKING, RANKING_MINIMIZE_MISSING);
    return await Promise.race([
      (async () => {
        const response = await transport(url, { headers: { "x-api-key": apiKey }, signal: controller.signal, redirect: "error" });
        if (response.status === 402 || response.status === 429)
          throw new HttpsError("resource-exhausted", "Recipe service quota is temporarily unavailable.");
        if (!response.ok) throw new HttpsError("internal", "Recipe service is unavailable.");
        const text = await response.text();
        if (text.length > 1000000) throw new Error("Oversized response");
        return decodeRecipes(JSON.parse(text), diagnostic);
      })(),
      new Promise((_, reject) => {
        timer = setTimeout(() => {
          controller.abort();
          reject(new HttpsError("deadline-exceeded", "Recipe service timed out."));
        }, timeoutMillis);
      }),
    ]);
  } catch (error) {
    if (error instanceof HttpsError) throw error;
    throw new HttpsError("internal", "Recipe service is unavailable.");
  } finally {
    clearTimeout(timer);
  }
}
module.exports = { suggestRecipes, MISSING_NAME_REASONS, PARAM_NUMBER, PARAM_RANKING, RANKING_MINIMIZE_MISSING };
