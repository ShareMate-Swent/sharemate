// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { createHash } = require("node:crypto");

const SHARED = "SHARED";
const FIVE_MINUTES_MS = 5 * 60 * 1000;
// Keep deduplication records beyond the seven-day function retry window.
const NOTIFICATION_RETENTION_MS = 8 * 24 * 60 * 60 * 1000;
const SUBMISSION_ID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
const RECEIPT_ITEM_ID = new RegExp(`^${SUBMISSION_ID}_(?:0|[1-9][0-9]?|edit_.+_[0-9]+)$`);
const INVALID_TOKEN_ERRORS = new Set([
  "messaging/invalid-registration-token",
  "messaging/registration-token-not-registered",
]);

const hash = (...parts) => createHash("sha256").update(JSON.stringify(parts)).digest("hex");

function boundedText(value, length) {
  return typeof value === "string" ? Array.from(value).slice(0, length).join("") : "";
}

// Incidents reuse the chat notification; messageType lets the app switch to incident wording,
// while older app versions still show them as an ordinary chat message.
const NOTIFIED_MESSAGE_TYPES = new Set(["TEXT", "INCIDENT"]);

function chatNotification(message) {
  const messageType = message?.type ?? "TEXT";
  if (!message?.senderId || !NOTIFIED_MESSAGE_TYPES.has(messageType)) return null;
  return {
    type: "CHAT_MESSAGE",
    messageType,
    senderName: boundedText(message.senderName, 80),
    text: boundedText(message.text, 300),
  };
}

// Notifies every household member except the author of a text or incident message.
async function handleChatMessage(db, messaging, householdId, messageId, message) {
  const content = chatNotification(message);
  if (!content) return;
  await sendToHousehold(db, messaging, householdId, messageId,
    uid => uid === message.senderId ? null : content);
}

async function memberName(db, uid) {
  const profile = (await db.collection("profiles").doc(uid).get()).data();
  return boundedText(profile?.displayName, 80);
}

async function handleItemAdded(db, messaging, itemId, item) {
  // Initial receipt batches and receipt corrections use deterministic IDs. Only items
  // created outside those flows should notify as individual additions.
  if (item?.sharing !== SHARED || RECEIPT_ITEM_ID.test(itemId)) return;
  const content = {
    type: "ITEM_ADDED",
    senderName: await memberName(db, item.ownerId),
    itemName: boundedText(item.name, 80),
  };
  await sendToHousehold(db, messaging, item.householdId, itemId,
    uid => uid === item.ownerId ? null : content);
}

async function handleReceiptAdded(db, messaging, ownerId, submissionId, receipt) {
  if (receipt?.ownerId !== ownerId || !Array.isArray(receipt.rows) || !receipt.rows.length) return;
  const items = db.collection("items");
  const refs = receipt.rows.map((_, index) => items.doc(`${submissionId}_${index}`));
  const documents = await db.getAll(...refs);
  // Verify ownership and sharing on the actual inventory documents before notifying the household.
  const count = documents.filter(snapshot => {
    const item = snapshot.data();
    return item?.ownerId === ownerId && item.householdId === receipt.householdId &&
      item.sharing === SHARED;
  }).length;
  if (!count) return;
  const content = {
    type: "RECEIPT_ADDED",
    senderName: await memberName(db, ownerId),
    count: String(count),
  };
  await sendToHousehold(db, messaging, receipt.householdId, submissionId,
    uid => uid === ownerId ? null : content);
}

function eatenBatchRef(db, householdId) {
  return db.collection("households").doc(householdId).collection("notificationState").doc("eaten");
}

async function queueEaten(db, queue, householdId, messageId, senderId, now = Date.now()) {
  const activeBatch = eatenBatchRef(db, householdId);
  const event = activeBatch.collection("events").doc(messageId);
  const batch = await db.runTransaction(async transaction => {
    const existing = (await transaction.get(event)).data();
    if (existing) return existing;
    const current = (await transaction.get(activeBatch)).data();
    const next = !current?.closed && Number(current?.dueAt) > now
      ? current : { batchId: hash(householdId, messageId), dueAt: now + FIVE_MINUTES_MS };
    transaction.create(event, {
      ...next,
      senderId,
      notificationExpireAt: new Date(Number(next.dueAt) + NOTIFICATION_RETENTION_MS),
    });
    if (next !== current) transaction.set(activeBatch, next);
    return next;
  });
  // Each event can recover an interrupted enqueue. The task ID is shared across the batch.
  try {
    await queue.enqueue({ householdId, batchId: batch.batchId }, {
      id: batch.batchId,
      scheduleTime: new Date(Math.max(now, Number(batch.dueAt))),
    });
  } catch (error) {
    if (error.code !== "functions/task-already-exists") throw error;
  }
}

async function deliverEatenBatch(db, messaging, householdId, batchId) {
  const activeBatch = eatenBatchRef(db, householdId);
  // Seal the batch against arrivals that raced dispatch before reading its events.
  await db.runTransaction(async transaction => {
    const current = (await transaction.get(activeBatch)).data();
    if (current?.batchId === batchId && !current.closed) {
      transaction.set(activeBatch, { ...current, closed: true });
    }
  });
  const { docs } = await activeBatch.collection("events").where("batchId", "==", batchId).get();
  const senders = docs.map(doc => doc.get("senderId"));
  await sendToHousehold(db, messaging, householdId, batchId,
    uid => eatenNotification(senders, uid));
}

function eatenNotification(senders, recipientId) {
  const count = senders.filter(sender => sender !== recipientId).length;
  return count ? { type: "FOOD_EATEN", count: String(count) } : null;
}

async function sendToHousehold(db, messaging, householdId, eventId, contentFor) {
  if (!householdId) return;
  const household = (await db.collection("households").doc(householdId).get()).data();
  if (household?.type !== SHARED || !Array.isArray(household.memberIds)) return;
  const sends = await Promise.allSettled(household.memberIds.map(async recipientId => {
    const content = contentFor(recipientId);
    if (!content) return;
    const tokens = await db.collection("users").doc(recipientId).collection("pushTokens").get();
    const results = await Promise.allSettled(tokens.docs.map(device => pushToDevice(
      db, messaging, device, { ...content, recipientId, householdId, eventId })));
    if (results.some(result => result.status === "rejected")) throw Error("Device delivery failed");
  }));
  if (sends.some(result => result.status === "rejected")) throw Error("Household delivery failed");
}

async function pushToDevice(db, messaging, device, data) {
  const { platform, token } = device.data();
  if (platform !== "ANDROID" || typeof token !== "string" || !token) return;
  const delivery = db.collection("householdNotificationDeliveries")
    .doc(hash(data.type, data.householdId, data.eventId, data.recipientId, token));
  if ((await delivery.get()).exists) return;
  try {
    await messaging.send({ token, data, android: { priority: "high" } });
  } catch (error) {
    if (!INVALID_TOKEN_ERRORS.has(error.code)) {
      console.warn("Household push delivery failed", { type: data.type, code: error.code });
      throw error;
    }
    // The device may have refreshed the token while the push was in flight.
    await db.runTransaction(async transaction => {
      const current = await transaction.get(device.ref);
      if (current.get("token") === token) transaction.delete(device.ref);
    });
    return;
  }
  const deliveredAt = new Date();
  await delivery.set({
    deliveredAt,
    notificationExpireAt: new Date(deliveredAt.getTime() + NOTIFICATION_RETENTION_MS),
  });
}

module.exports = {
  chatNotification, deliverEatenBatch, handleChatMessage, handleItemAdded, handleReceiptAdded,
  queueEaten, sendToHousehold,
};
