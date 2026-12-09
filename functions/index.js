// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
const { onCall } = require("firebase-functions/v2/https");
const { onDocumentCreated, onDocumentDeleted } = require("firebase-functions/v2/firestore");

const SETTLEMENT_REGION = "europe-west6";
/** Deleting a large household can take a while; the default 60 seconds is too short. */
const DELETE_HOUSEHOLD_TIMEOUT_SECONDS = 300;

let db;
function database() {
  if (!db) {
    const { initializeApp } = require("firebase-admin/app");
    const { getFirestore } = require("firebase-admin/firestore");
    db = getFirestore(initializeApp());
    db.settings({ useBigInt: true });
  }
  return db;
}

let storageBucket;
function bucket() {
  if (!storageBucket) {
    const { getStorage } = require("firebase-admin/storage");
    database();
    storageBucket = getStorage().bucket();
  }
  return storageBucket;
}

exports.recordSettlement = onCall({ region: SETTLEMENT_REGION }, (request) => {
  const { recordSettlement } = require("./settlements");
  return recordSettlement(database(), request.auth?.uid, request.data);
});

exports.recordExpense = onCall({ region: SETTLEMENT_REGION }, (request) => {
  const { recordExpense } = require("./expenses");
  return recordExpense(database(), request.auth?.uid, request.data);
});

exports.recordManualDebt = onCall({ region: SETTLEMENT_REGION }, (request) => {
  const { recordManualDebt } = require("./expenses");
  return recordManualDebt(database(), request.auth?.uid, request.data);
});
exports.changeManualDebt = onCall({ region: SETTLEMENT_REGION }, (request) => {
  const { changeManualDebt } = require("./manual-debt-corrections");
  return changeManualDebt(database(), request.auth?.uid, request.data);
});

exports.correctReceipt = onCall({ region: SETTLEMENT_REGION }, (request) => {
  return require("./receipt-corrections").correctReceipt(database(), request.auth?.uid, request.data);
});
exports.recoverLegacyReceiptExpenseV1 = onCall({ region: SETTLEMENT_REGION }, (request) => {
  const { recoverLegacyReceiptExpense } = require("./expenses");
  return recoverLegacyReceiptExpense(database(), request.auth?.uid, request.data);
});
exports.deleteReceipt = onCall({ region: SETTLEMENT_REGION }, (request) => {
  const firestore = database();
  const { getStorage } = require('firebase-admin/storage');
  return require("./receipt-deletions").deleteReceipt(firestore, request.auth?.uid, request.data,
    path => getStorage().bucket().file(path).delete({ ignoreNotFound: true }));
});

exports.cleanupDeletedHouseholdReceipts = onDocumentDeleted(
  { document: "households/{householdId}", region: SETTLEMENT_REGION, retry: true },
  async event => {
    const firestore = database();
    const { getStorage } = require("firebase-admin/storage");
    await require("./household-receipt-cleanup").cleanupHouseholdReceipts(
      firestore, getStorage().bucket(), event.params.householdId);
  });

exports.deletePrivateHousehold = onCall(
  { region: SETTLEMENT_REGION, timeoutSeconds: DELETE_HOUSEHOLD_TIMEOUT_SECONDS },
  (request) => {
    const { deletePrivateHousehold } = require("./private-household");
    return deletePrivateHousehold(database(), bucket(), request.auth?.uid, request.data);
  });

// Recipe callables bind the same server-only key; it is never shipped with Android.
const { defineSecret } = require("firebase-functions/params");
const recipeApiKey = defineSecret("SPOONACULAR_API_KEY");
exports.suggestRecipes = onCall(
  { region: "europe-west6", secrets: [recipeApiKey], timeoutSeconds: 15 },
  request => require("./recipes").suggestRecipes(
    database(), request.auth?.uid, request.data, () => recipeApiKey.value()));

const { onTaskDispatched } = require("firebase-functions/v2/tasks");
const EATEN_BATCH_FUNCTION = "deliverEatenNotificationBatch";

function householdNotifications() {
  const db = database();
  const { getMessaging } = require("firebase-admin/messaging");
  return { db, messaging: getMessaging(), notifications: require("./household-notifications") };
}

function onHouseholdNotification(document, handle) {
  return onDocumentCreated({ document, region: SETTLEMENT_REGION, retry: true }, async event => {
    const data = event.data?.data();
    if (data) await handle(householdNotifications(), event.params, data);
  });
}

exports.notifyHouseholdChat = onHouseholdNotification(
  "households/{householdId}/messages/{messageId}",
  async ({ db, messaging, notifications }, { householdId, messageId }, message) => {
    if (message.type === "EATEN" && message.senderId) {
      const { getFunctions } = require("firebase-admin/functions");
      const queue = getFunctions().taskQueue(`locations/${SETTLEMENT_REGION}/functions/${EATEN_BATCH_FUNCTION}`);
      await notifications.queueEaten(db, queue, householdId, messageId, message.senderId);
      return;
    }
    const content = notifications.chatNotification(message);
    if (content) await notifications.sendToHousehold(db, messaging, householdId, messageId,
      uid => uid === message.senderId ? null : content);
  });

exports.notifyHouseholdItem = onHouseholdNotification("items/{itemId}",
  ({ db, messaging, notifications }, { itemId }, item) =>
    notifications.handleItemAdded(db, messaging, itemId, item));

exports.notifyHouseholdReceipt = onHouseholdNotification(
  "users/{ownerId}/inventorySubmissions/{submissionId}",
  ({ db, messaging, notifications }, { ownerId, submissionId }, receipt) =>
    notifications.handleReceiptAdded(db, messaging, ownerId, submissionId, receipt));

exports[EATEN_BATCH_FUNCTION] = onTaskDispatched(
  { region: SETTLEMENT_REGION, retryConfig: { maxAttempts: 5, minBackoffSeconds: 30 } },
  ({ data: { householdId, batchId } }) => {
    const { db, messaging, notifications } = householdNotifications();
    return notifications.deliverEatenBatch(db, messaging, householdId, batchId);
  });

// Details use the same server-only secret, but a separately approved atomic quota.
exports.getRecipeDetails = onCall(
  { region: "europe-west6", secrets: [recipeApiKey], timeoutSeconds: 15 },
  request => require("./recipe-details").getRecipeDetails(
    database(), request.auth?.uid, request.data, () => recipeApiKey.value()));
