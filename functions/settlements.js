// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { HttpsError } = require("firebase-functions/v2/https");
const { FieldValue, Timestamp } = require("firebase-admin/firestore");

const { HOUSEHOLDS, FINANCE_METADATA, SETTLEMENT_REVISION, SHARED_FRIDGE_TYPE,
  EXPENSES, SETTLEMENTS, LAST_SETTLEMENT_ID, LATEST_SETTLEMENT, RECORDED_AT,
  CREATED_AT, VOIDED_AT, MAX_CENTS, isId } = require("./finance-common");
const INVALID_SETTLEMENT_CODE = "invalid-argument";
const INVALID_SETTLEMENT_MESSAGE = "Invalid settlement.";
const settlementFields = ["id", "householdId", "payerId", "recipientId", "amountCents"];
const expenseFields = ["id", "householdId", "paidBy", "totalAmountCents"];
const legacyExpenseFields = [...expenseFields, "shares"];
const directExpenseFields = [...expenseFields, "authorId", "participants", "createdAt"];

function hasFields(value, fields) {
  return value && typeof value === "object" && !Array.isArray(value) &&
    Object.keys(value).length === fields.length &&
    fields.every((field) => Object.hasOwn(value, field));
}

function validSettlement(value) {
  return hasFields(value, settlementFields) &&
    [value.id, value.householdId, value.payerId, value.recipientId].every(isId) &&
    value.payerId !== value.recipientId &&
    typeof value.amountCents === "bigint" && value.amountCents > 0n &&
    value.amountCents <= MAX_CENTS;
}

function requireLedger(condition) {
  if (!condition) throw new HttpsError("failed-precondition", "Invalid household ledger.");
}

function add(nets, userId, delta) {
  nets.set(userId, (nets.get(userId) ?? 0n) + delta);
}

function expenseShares(expense) {
  if (hasFields(expense, legacyExpenseFields)) {
    requireLedger(expense.shares && Object.getPrototypeOf(expense.shares) === Object.prototype);
    const shares = Object.entries(expense.shares);
    let remaining = expense.totalAmountCents;
    for (const [userId, share] of shares) {
      requireLedger(isId(userId) && typeof share === "bigint" && share >= 0n);
      remaining -= share;
    }
    requireLedger(remaining === 0n);
    return shares;
  }

  const { authorId, participants, paidBy, createdAt, totalAmountCents } = expense;
  requireLedger(hasFields(expense, directExpenseFields) && isId(authorId) &&
    createdAt instanceof Timestamp && Array.isArray(participants) && participants.length > 0 &&
    participants.every(isId) && new Set(participants).size === participants.length &&
    (authorId === paidBy || (participants.length === 1 && participants[0] === authorId)));
  // Match EqualSplit: distribute remainder cents in ascending user-ID order.
  const count = BigInt(participants.length);
  const base = totalAmountCents / count;
  const remainder = totalAmountCents % count;
  return [...participants].sort().map((userId, index) =>
    [userId, base + (BigInt(index) < remainder ? 1n : 0n)]);
}

function applyExpense(nets, document, householdId) {
  const { voidedAt, ...expense } = document.data();
  requireLedger(expense.id === document.id &&
    expense.householdId === householdId && isId(expense.paidBy) &&
    typeof expense.totalAmountCents === "bigint" && expense.totalAmountCents > 0n &&
    (voidedAt == null || voidedAt instanceof Timestamp));
  const shares = expenseShares(expense);
  if (voidedAt != null) return;
  for (const [userId, share] of shares) {
    add(nets, userId, -share);
  }
  add(nets, expense.paidBy, expense.totalAmountCents);
}

function applySettlement(nets, document, householdId) {
  const { [CREATED_AT]: createdAt, [VOIDED_AT]: voidedAt, ...payment } = document.data();
  // A legacy payment has no creation timestamp. A direct payment has a server timestamp.
  requireLedger(validSettlement(payment) && payment.id === document.id &&
    payment.householdId === householdId &&
    (createdAt === undefined || createdAt instanceof Timestamp) &&
    (voidedAt == null || voidedAt instanceof Timestamp));
  if (voidedAt != null) return;
  add(nets, payment.payerId, payment.amountCents);
  add(nets, payment.recipientId, -payment.amountCents);
}

// Match debtor and creditor intervals in the same lexical order as BalanceCalculator.
function debtLimit(nets, payerId, recipientId) {
  let debit = 0n;
  let credit = 0n;
  let payerEnd = 0n;
  let recipientEnd = 0n;
  for (const userId of [...nets.keys()].sort()) {
    const net = nets.get(userId);
    if (net < 0n) debit -= net;
    if (net > 0n) credit += net;
    if (userId === payerId) payerEnd = debit;
    if (userId === recipientId) recipientEnd = credit;
  }
  const payerNet = nets.get(payerId) ?? 0n;
  const recipientNet = nets.get(recipientId) ?? 0n;
  if (payerNet >= 0n || recipientNet <= 0n) return 0n;
  const payerStart = payerEnd + payerNet;
  const recipientStart = recipientEnd - recipientNet;
  const start = payerStart > recipientStart ? payerStart : recipientStart;
  const end = payerEnd < recipientEnd ? payerEnd : recipientEnd;
  return end > start ? end - start : 0n;
}

async function recordSettlement(db, uid, request) {
  if (!uid) throw new HttpsError("unauthenticated", "Sign in to record a settlement.");
  // Decimal strings preserve all signed 64-bit cents across the callable JSON boundary.
  if (!hasFields(request, settlementFields) || typeof request.amountCents !== "string" ||
      !/^[1-9][0-9]{0,18}$/.test(request.amountCents)) {
    throw new HttpsError(INVALID_SETTLEMENT_CODE, INVALID_SETTLEMENT_MESSAGE);
  }
  const payment = { ...request, amountCents: BigInt(request.amountCents) };
  if (!validSettlement(payment)) {
    throw new HttpsError(INVALID_SETTLEMENT_CODE, INVALID_SETTLEMENT_MESSAGE);
  }
  if (uid !== payment.payerId) {
    throw new HttpsError("permission-denied", "Only the payer can record this settlement.");
  }

  const household = db.collection(HOUSEHOLDS).doc(payment.householdId);
  const settlements = household.collection(SETTLEMENTS);
  const operation = settlements.doc(payment.id);
  const revision = household.collection(FINANCE_METADATA).doc(SETTLEMENT_REVISION);
  const rejection = await db.runTransaction(async (transaction) => {
    try {
      const parent = (await transaction.get(household)).data();
      if (parent?.type !== SHARED_FRIDGE_TYPE || !Array.isArray(parent.memberIds) ||
          !parent.memberIds.includes(uid)) {
        throw new HttpsError("permission-denied", "Shared household membership is required.");
      }

      const existing = (await transaction.get(operation)).data();
      if (existing) {
        if (!settlementFields.every((field) => existing[field] === payment[field])) {
          throw new HttpsError("already-exists", "Settlement ID is already in use.");
        }
        return;
      }
      // Force new settlements to conflict even when they use different operation IDs.
      await transaction.get(revision);
      const expenses = await transaction.get(household.collection(EXPENSES));
      const history = await transaction.get(settlements);
      const nets = new Map();
      for (const document of expenses.docs) applyExpense(nets, document, payment.householdId);
      for (const document of history.docs) applySettlement(nets, document, payment.householdId);
      if (payment.amountCents > debtLimit(nets, uid, payment.recipientId)) {
        throw new HttpsError("failed-precondition", "The settlement exceeds the outstanding debt.");
      }

      transaction.create(operation, payment);
      transaction.set(household.collection(FINANCE_METADATA).doc(LATEST_SETTLEMENT), {
        [RECORDED_AT]: FieldValue.serverTimestamp(),
      });
      transaction.set(revision, { [LAST_SETTLEMENT_ID]: payment.id });
    } catch (error) {
      // Complete an attempt with no writes before reporting an expected validation rejection.
      // The Firestore SDK can otherwise release its read locks asynchronously after rollback.
      if (error instanceof HttpsError) return error;
      throw error;
    }
  });
  if (rejection) throw rejection;
  return request;
}

module.exports = { recordSettlement };
