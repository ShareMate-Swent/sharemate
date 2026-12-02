// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { recipeError, safeRecipeError, withRecipeCooldown } = require("./recipe-errors");
const { isId } = require("./finance-common");
const { reserveRecipeRequest } = require("./recipe-rate-limit");
const RESULT_LIMIT = 10;
const MAX_INGREDIENTS = 50;
const TIMEOUT_MILLIS = 8000;

function decodeRecipes(rows) {
  if (!Array.isArray(rows) || rows.length > RESULT_LIMIT) throw new Error("Invalid recipes");
  const recipes = rows.map(row => {
    if (!row || !Number.isSafeInteger(row.id) || row.id <= 0 ||
        typeof row.title !== "string" || !row.title.trim() || row.title.length > 200 ||
        ![row.usedIngredientCount, row.missedIngredientCount].every(n =>
          Number.isInteger(n) && n >= 0 && n <= 2147483647)) throw new Error("Invalid recipe");
    const imageUrl = row.image ?? null;
    if (imageUrl !== null && (typeof imageUrl !== "string" || imageUrl.length > 2048 ||
        new URL(imageUrl).protocol !== "https:")) throw new Error("Invalid image");
    return { id: String(row.id), title: row.title, imageUrl,
      matchingIngredientCount: row.usedIngredientCount, missingIngredientCount: row.missedIngredientCount };
  });
  if (new Set(recipes.map(row => row.id)).size !== recipes.length) throw new Error("Duplicate recipes");
  return { recipes };
}

/** HTTP transport is injectable; production always uses the fixed HTTPS provider endpoint. */
async function suggestRecipes(db, uid, data, key, transport = fetch, timeoutMillis = TIMEOUT_MILLIS) {
  if (!uid) throw recipeError("authentication");
  if (!data || Object.keys(data).sort().join() !== "householdId,ingredients" ||
      !isId(data.householdId) || !Array.isArray(data.ingredients) ||
      data.ingredients.length < 1 || data.ingredients.length > MAX_INGREDIENTS ||
      !data.ingredients.every(name => typeof name === "string" && name.trim().length > 0 &&
        name.length <= 80 && !/[\u0000-\u001f\u007f]/.test(name))) {
    throw recipeError("invalid_request");
  }
  let home;
  try {
    home = (await db.collection("households").doc(data.householdId).get()).data();
  } catch (_) {
    throw recipeError("service", {}, "internal");
  }
  if (!Array.isArray(home?.memberIds) || !home.memberIds.includes(uid))
    throw recipeError("access");
  const controller = new AbortController();
  let timer;
  let eligibleAt;
  try {
    const apiKey = key();
    if (typeof apiKey !== "string" || !apiKey.trim())
      throw recipeError("configuration");
    eligibleAt = await reserveRecipeRequest(db, uid);
    const url = new URL("https://api.spoonacular.com/recipes/findByIngredients");
    url.searchParams.set("ingredients", data.ingredients.join(","));
    url.searchParams.set("number", String(RESULT_LIMIT));
    return await Promise.race([
      (async () => {
        const response = await transport(url, { headers: { "x-api-key": apiKey }, signal: controller.signal, redirect: "error" });
        if (response.status === 402 || response.status === 429)
          throw recipeError("provider_quota");
        if (!response.ok) throw recipeError("service", {}, "internal");
        const text = await response.text();
        if (text.length > 1000000) throw recipeError("malformed");
        try { return decodeRecipes(JSON.parse(text)); } catch (_) { throw recipeError("malformed"); }
      })(),
      new Promise((_, reject) => {
        timer = setTimeout(() => {
          controller.abort();
          reject(recipeError("timeout"));
        }, timeoutMillis);
      }),
    ]);
  } catch (error) {
    const safe = safeRecipeError(error, "internal");
    throw withRecipeCooldown(safe, eligibleAt);
  } finally {
    clearTimeout(timer);
  }
}
module.exports = { suggestRecipes };
