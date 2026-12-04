// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { createHash } = require("node:crypto");
const { HttpsError } = require("firebase-functions/v2/https");
const { recipeError, nextUtcDay } = require("./recipe-errors");
// Approved policy: independent of suggestion reservations. Each provider attempt costs 1 point.
const DETAIL_POLICY = Object.freeze({ userDaily: 20, projectDaily: 60, cooldownMillis: 2000 });
function detailBudgetRefs(db, uid) {
  const collection = db.collection("recipeDetailBudgets");
  return [collection.doc(createHash("sha256").update(uid).digest("hex")), collection.doc("project")];
}
/** The composition-root Firestore client uses useBigInt; reject lossy or string coercions. */
function storedInteger(value) {
  if (typeof value !== "number" && typeof value !== "bigint") throw new Error("Invalid stored integer");
  const number = Number(value);
  if (!Number.isSafeInteger(number)) throw new Error("Invalid stored integer");
  return number;
}
function budget(snapshot, limit, current) {
  const raw = snapshot.exists ? snapshot.data() : null;
  const previous = raw ? { day: raw.day, count: storedInteger(raw.count), lastAcceptedAt: storedInteger(raw.lastAcceptedAt) } : null;
  const day = new Date(current).toISOString().slice(0, 10);
  if (previous && (!Number.isInteger(previous.count) || previous.count < 1 || previous.count > limit ||
      !Number.isSafeInteger(previous.lastAcceptedAt) || previous.lastAcceptedAt < 0 ||
      previous.day !== new Date(previous.lastAcceptedAt).toISOString().slice(0, 10)))
    throw new Error("Invalid detail budget");
  return { previous, day, count: previous?.day === day ? previous.count : 0 };
}
/** Both counters change atomically before HTTP. Never refund an attempted provider request. */
async function reserveRecipeDetail(db, uid, now = Date.now) {
  try {
    const [userRef, projectRef] = detailBudgetRefs(db, uid);
    return await db.runTransaction(async tx => {
      const [userSnap, projectSnap] = await Promise.all([tx.get(userRef), tx.get(projectRef)]);
      const current = now();
      if (!Number.isSafeInteger(current) || current < 0) throw new Error("Invalid clock");
      const user = budget(userSnap, DETAIL_POLICY.userDaily, current);
      const project = budget(projectSnap, DETAIL_POLICY.projectDaily, current);
      const remaining = Math.max(0,
        user.previous ? user.previous.lastAcceptedAt + DETAIL_POLICY.cooldownMillis - current : 0,
        project.previous ? project.previous.lastAcceptedAt - current : 0);
      if (user.count >= DETAIL_POLICY.userDaily || project.count >= DETAIL_POLICY.projectDaily)
        throw recipeError(user.count >= DETAIL_POLICY.userDaily ? "user_daily" : "project_daily", {
          resetAtEpochMillis: nextUtcDay(current), retryAfterMillis: Math.max(nextUtcDay(current) - current, remaining) });
      if (remaining > 0) throw recipeError("cooldown", { retryAfterMillis: remaining });
      tx.set(userRef, { day: user.day, count: user.count + 1, lastAcceptedAt: current });
      tx.set(projectRef, { day: project.day, count: project.count + 1, lastAcceptedAt: current });
      return current + DETAIL_POLICY.cooldownMillis;
    });
  } catch (error) {
    if (error instanceof HttpsError && error.code === "resource-exhausted") throw error;
    throw recipeError("service", {}, "internal");
  }
}
module.exports = { DETAIL_POLICY, detailBudgetRefs, reserveRecipeDetail };
