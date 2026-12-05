// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { createHash } = require("node:crypto");
const { HttpsError } = require("firebase-functions/v2/https");
const logger = require("firebase-functions/logger");
const { storedInteger } = require("./stored-integer");
const { recipeError, nextUtcDay } = require("./recipe-errors");
const DAILY_LIMIT = 10;
const MIN_INTERVAL_MILLIS = 30000;

/** Admin-only root collection: existing Firestore rules grant clients no access. */
function recipeBudgetDocument(db, uid) {
  const id = createHash("sha256").update(uid).digest("hex");
  return db.collection("recipeRequestBudgets").doc(id);
}

/** Normalize and validate an existing budget before applying time-dependent limits. */
function parseStoredBudget(stored) {
  if (stored == null) return null;
  const budget = { day: stored.day, count: storedInteger(stored.count),
    lastAcceptedAt: storedInteger(stored.lastAcceptedAt) };
  if (budget.count < 1 || budget.count > DAILY_LIMIT || budget.lastAcceptedAt < 0 ||
      budget.day !== new Date(budget.lastAcceptedAt).toISOString().slice(0, 10)) {
    throw new Error("Invalid budget");
  }
  return budget;
}

/** Reserve before HTTP, never refund. The server clock is re-read on transaction retries. */
async function reserveRecipeRequest(db, uid, now = Date.now) {
  try {
    const ref = recipeBudgetDocument(db, uid);
    return await db.runTransaction(async tx => {
      const snapshot = await tx.get(ref);
      const previous = parseStoredBudget(snapshot.exists ? snapshot.data() : null);
      const current = now();
      if (!Number.isSafeInteger(current) || current < 0) throw new Error("Invalid clock");
      const day = new Date(current).toISOString().slice(0, 10);
      const count = previous?.day === day ? previous.count : 0;
      // Also applies across midnight; clock rollback cannot reopen an earlier day's allowance.
      const remaining = previous ? Math.max(0, previous.lastAcceptedAt + MIN_INTERVAL_MILLIS - current) : 0;
      if (count >= DAILY_LIMIT) throw recipeError("user_daily", {
        resetAtEpochMillis: nextUtcDay(current), retryAfterMillis: Math.max(nextUtcDay(current) - current, remaining) });
      if (remaining > 0) throw recipeError("cooldown", { retryAfterMillis: remaining });
      tx.set(ref, { day, count: count + 1, lastAcceptedAt: current });
      return current + MIN_INTERVAL_MILLIS;
    });
  } catch (error) {
    if (error instanceof HttpsError && error.code === "resource-exhausted") throw error;
    logger.warn("Recipe quota reservation failed.");
    throw recipeError("service", {}, "internal");
  }
}
module.exports = { reserveRecipeRequest, recipeBudgetDocument };
