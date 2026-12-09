// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { createHash } = require("node:crypto");
const { storedInteger } = require("./stored-integer");

const USER_DAILY_LIMIT = 2;
const PROJECT_DAILY_LIMIT = 15;
const PROJECT_COOLDOWN_MILLIS = 30000;

function utcDay(millis) {
  return new Date(millis).toISOString().split("T")[0];
}

function readCounter(snapshot, limit) {
  if (!snapshot.exists) return null;
  const raw = snapshot.data();
  const count = storedInteger(raw.count);
  const lastAcceptedAt = storedInteger(raw.lastAcceptedAt);
  if (count < 1 || count > limit || lastAcceptedAt < 0 || raw.day !== utcDay(lastAcceptedAt)) {
    throw new Error("Invalid normalization budget");
  }
  return { day: raw.day, count, lastAcceptedAt };
}

/** Reserve both counters atomically. A committed slot is consumed even if dispatch fails. */
async function reserveNormalizationAttempt(db, uid, nowMillis) {
  if (typeof uid !== "string" || !uid || !Number.isSafeInteger(nowMillis) || nowMillis < 0) return false;
  try {
    const day = utcDay(nowMillis);
    const collection = db.collection("ingredientNormalizationBudgets");
    const userRef = collection.doc(createHash("sha256").update(uid).digest("hex"));
    const projectRef = collection.doc("project");
    return await db.runTransaction(async tx => {
      const [userSnap, projectSnap] = await tx.getAll(userRef, projectRef);
      const user = readCounter(userSnap, USER_DAILY_LIMIT);
      const project = readCounter(projectSnap, PROJECT_DAILY_LIMIT);
      const userCount = user?.day === day ? user.count : 0;
      const projectCount = project?.day === day ? project.count : 0;
      if (userCount >= USER_DAILY_LIMIT || projectCount >= PROJECT_DAILY_LIMIT ||
          (project && nowMillis - project.lastAcceptedAt < PROJECT_COOLDOWN_MILLIS)) return false;

      tx.set(userRef, { day, count: userCount + 1, lastAcceptedAt: nowMillis });
      tx.set(projectRef, { day, count: projectCount + 1, lastAcceptedAt: nowMillis });
      return true;
    });
  } catch {
    return false;
  }
}

module.exports = { reserveNormalizationAttempt };
