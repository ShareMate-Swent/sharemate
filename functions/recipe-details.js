// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { recipeError, safeRecipeError, withRecipeCooldown } = require("./recipe-errors");
const { isId } = require("./finance-common");
const { reserveRecipeDetail } = require("./recipe-detail-budget");
const MAX_TEXT = 10000;
function text(value, max = MAX_TEXT) {
  return typeof value === "string" && value.trim() && value.length <= max ? value.trim() : null;
}
function httpsUrl(value) {
  try {
    const url = new URL(value);
    return typeof value === "string" && value.length <= 2048 && url.protocol === "https:" &&
      url.hostname && !url.username && !url.password ? url.href : null;
  } catch (_) { return null; }
}
function recipeId(value) {
  return typeof value === "string" && /^[1-9][0-9]{0,15}$/.test(value) && Number.isSafeInteger(Number(value));
}
/** Required identity/title are strict; unusable optional rows are skipped with visible partial state. */
function mapDetails(row, id) {
  if (!row || row.id !== Number(id) || !text(row.title, 200))
    throw recipeError("malformed");
  let partial = false;
  function rows(value, limit) {
    if (value == null) return [];
    if (!Array.isArray(value)) { partial = true; return []; }
    if (value.length > limit) partial = true;
    return value.slice(0, limit);
  }
  const ingredients = rows(row.extendedIngredients, 250).flatMap(item => {
    const name = text(item?.name, 200);
    if (!name) { partial = true; return []; }
    const amount = typeof item.amount === "number" && Number.isFinite(item.amount) && item.amount >= 0 ? item.amount : null;
    return [{ name, amount, unit: text(item.unit, 80), original: text(item.original, 1000) }];
  });
  let totalSteps = 0;
  const sections = rows(row.analyzedInstructions, 50).flatMap(section => {
    if (!section || typeof section !== "object") { partial = true; return []; }
    const steps = rows(section.steps, 250).flatMap(step => {
      const instruction = text(step?.step);
      if (!instruction) { partial = true; return []; }
      if (totalSteps >= 250) { partial = true; return []; }
      totalSteps++;
      return [{ number: Number.isSafeInteger(step.number) && step.number > 0 ? step.number : null, text: instruction }];
    });
    return steps.length ? [{ name: text(section.name, 200), steps }] : [];
  });
  return { id, title: row.title.trim(), imageUrl: httpsUrl(row.image), sourceUrl: httpsUrl(row.sourceUrl),
    ingredients, sections, instructionText: sections.length ? null : text(row.instructions), partial };
}
/** Fixed host, one information request, no optional nutrition/wine/taste charges. */
async function getRecipeDetails(db, uid, data, key, transport = fetch, timeoutMillis = 8000) {
  if (!uid) throw recipeError("authentication");
  if (!data || Object.keys(data).sort().join() !== "householdId,recipeId" || !isId(data.householdId) || !recipeId(data.recipeId))
    throw recipeError("invalid_request");
  let home;
  try { home = (await db.collection("households").doc(data.householdId).get()).data(); }
  catch (_) { throw recipeError("service", {}, "internal"); }
  if (!Array.isArray(home?.memberIds) || !home.memberIds.includes(uid))
    throw recipeError("access");
  let apiKey;
  try { apiKey = key(); } catch (_) { throw recipeError("configuration"); }
  if (typeof apiKey !== "string" || !apiKey.trim()) throw recipeError("configuration");
  const url = new URL(`https://api.spoonacular.com/recipes/${data.recipeId}/information`);
  url.searchParams.set("includeNutrition", "false");
  url.searchParams.set("addWinePairing", "false");
  url.searchParams.set("addTasteData", "false");
  const eligibleAt = await reserveRecipeDetail(db, uid);
  const controller = new AbortController();
  let timer;
  try {
    return await Promise.race([
      (async () => {
        const response = await transport(url, { headers: { "x-api-key": apiKey }, signal: controller.signal, redirect: "error" });
        if (response.status === 404) throw recipeError("not_found");
        if ([402, 429].includes(response.status)) throw recipeError("provider_quota");
        if (!response.ok) throw recipeError("service");
        const body = await response.text();
        if (body.length > 1000000) throw recipeError("malformed");
        let row;
        try { row = JSON.parse(body); } catch (_) { throw recipeError("malformed"); }
        return mapDetails(row, data.recipeId);
      })(),
      new Promise((_, reject) => { timer = setTimeout(() => { controller.abort();
        reject(recipeError("timeout")); }, timeoutMillis); }),
    ]);
  } catch (error) {
    const safe = safeRecipeError(error);
    throw withRecipeCooldown(safe, eligibleAt);
  } finally { clearTimeout(timer); }
}
module.exports = { getRecipeDetails, mapDetails, recipeId, httpsUrl };
