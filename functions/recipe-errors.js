// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { HttpsError } = require("firebase-functions/v2/https");
const reasons = Object.freeze({
  authentication: ["unauthenticated", "Sign in first."],
  access: ["permission-denied", "Household membership required."],
  invalid_request: ["invalid-argument", "Invalid recipe request."],
  not_found: ["not-found", "Recipe unavailable."],
  configuration: ["failed-precondition", "Recipe service is not configured."],
  service: ["unavailable", "Recipe service unavailable."],
  malformed: ["data-loss", "Invalid recipe response."],
  timeout: ["deadline-exceeded", "Recipe request timed out."],
  cooldown: ["resource-exhausted", "Please wait before requesting recipes again."],
  user_daily: ["resource-exhausted", "Daily recipe allowance reached."],
  project_daily: ["resource-exhausted", "Daily recipe service allowance reached."],
  provider_quota: ["resource-exhausted", "Recipe provider allowance unavailable."],
});
/** Versioned, JSON-safe and allowlisted: never copy provider diagnostics or identifiers. */
function recipeError(reason, timing = {}, code) {
  if (!Object.hasOwn(reasons, reason)) throw new Error("Unknown recipe failure category");
  const details = { version: 1, reason };
  for (const key of ["retryAfterMillis", "resetAtEpochMillis"]) {
    const value = timing?.[key];
    if (key === "resetAtEpochMillis" && !["user_daily", "project_daily"].includes(reason)) continue;
    if (key === "retryAfterMillis" && !["service", "malformed", "timeout", "cooldown", "user_daily", "project_daily"].includes(reason)) continue;
    if (typeof value === "number" && Number.isSafeInteger(value) && value >= 0) details[key] = value;
  }
  return new HttpsError(code || reasons[reason][0], reasons[reason][1], details);
}
/** Even a typed exception is reconstructed: raw exception messages/details are never relayed. */
function safeRecipeError(error, fallbackCode = "unavailable") {
  if (error instanceof HttpsError && error.details?.version === 1 && Object.hasOwn(reasons, error.details.reason))
    return recipeError(error.details.reason, error.details, error.code);
  return recipeError("service", {}, fallbackCode);
}
/** Failed provider attempts remain charged; expose their known remaining application cooldown. */
function withRecipeCooldown(error, eligibleAt, now = Date.now) {
  const reason = error.details?.version === 1 ? error.details.reason : null;
  if (!["service", "malformed", "timeout"].includes(reason) || !Number.isSafeInteger(eligibleAt)) return error;
  return recipeError(reason, { retryAfterMillis: Math.max(0, eligibleAt - now()) }, error.code);
}
function nextUtcDay(current) {
  return Date.parse(new Date(current).toISOString().slice(0, 10) + "T00:00:00Z") + 86400000;
}
module.exports = { recipeError, safeRecipeError, withRecipeCooldown, nextUtcDay };
