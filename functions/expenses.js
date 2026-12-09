// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { HttpsError } = require("firebase-functions/v2/https");

const FIELDS = ["id", "householdId", "paidBy", "totalAmountCents", "shares"];
// Account that queued the expense; never stored, only matched against the caller.
const SUBMITTER_ID = "submitterId";
const MAX_EXPENSE_CENTS = 100_000_000n;
const RECOVERY_CONFIG = "financeOperations/legacyReceiptRecovery";
const INVENTORY_CUTOFF = "inventoryCreatedBeforeMillis";
const { HOUSEHOLDS, FINANCE_METADATA, SETTLEMENT_REVISION, SHARED_FRIDGE_TYPE,
  EXPENSES, EXPENSE_SUBMISSIONS, INVENTORY_SUBMISSIONS, INCLUDED_IN_EXPENSE, LAST_EXPENSE_ID,
  MANUAL_DEBT_DELETIONS, MANUAL_DEBT_PREFIX, RECEIPT_DELETIONS, USERS, isId } = require("./finance-common");

function cents(value, positive = false) {
  if (typeof value !== "string" || !/^(0|[1-9][0-9]{0,18})$/.test(value)) return null;
  const amount = BigInt(value);
  return amount <= MAX_EXPENSE_CENTS && (!positive || amount > 0n) ? amount : null;
}

function parseExpense(request) {
  if (!request || typeof request !== "object" || Array.isArray(request) ||
      Object.keys(request).length !== FIELDS.length ||
      !FIELDS.every((key) => Object.hasOwn(request, key)) ||
      ![request.id, request.householdId, request.paidBy].every(isId) ||
      !request.shares || Object.getPrototypeOf(request.shares) !== Object.prototype) return null;
  const total = cents(request.totalAmountCents, true);
  const entries = Object.entries(request.shares);
  if (total === null || entries.length === 0) return null;
  let remaining = total;
  const shares = {};
  for (const [userId, value] of entries) {
    const amount = cents(value);
    if (!isId(userId) || amount === null || amount > remaining) return null;
    remaining -= amount;
    // Define own properties safely even for IDs such as "constructor".
    Object.defineProperty(shares, userId, { value: amount, enumerable: true });
  }
  return remaining === 0n ? { ...request, totalAmountCents: total, shares } : null;
}

function sameExpense(existing, expense) {
  return Object.keys(existing).length === FIELDS.length &&
    FIELDS.filter((key) => key !== "shares").every((key) => existing[key] === expense[key]) &&
    existing.shares && Object.keys(existing.shares).length === Object.keys(expense.shares).length &&
    Object.entries(expense.shares).every(([key, amount]) =>
      Object.hasOwn(existing.shares, key) && existing.shares[key] === amount);
}

function sharedSubtotal(rows) {
  let total = 0n;
  for (const row of rows) {
    if (!row || (Object.hasOwn(row, INCLUDED_IN_EXPENSE) && typeof row[INCLUDED_IN_EXPENSE] !== "boolean"))
      return null;
    if (row[INCLUDED_IN_EXPENSE] === false) continue;
    if (typeof row.priceCents !== "bigint" || row.priceCents < 0n) return null;
    total += row.priceCents;
  }
  return total;
}

/**
 * A manual debt's debtors are its shares, each positive, and never the creditor (`paidBy`). The
 * creditor may record what one or more members owe them (only when [allowCreditor]); a debtor
 * records only their own debt to one creditor. parseExpense already checks the shares' total.
 */
function isOwnManualDebt(expense, uid, allowCreditor) {
  const debtors = Object.keys(expense.shares);
  if (debtors.length === 0 || debtors.includes(expense.paidBy) ||
      !debtors.every((debtor) => expense.shares[debtor] > 0n)) return false;
  return (allowCreditor && expense.paidBy === uid) || (debtors.length === 1 && debtors[0] === uid);
}

async function recordExpense(db, uid, request, { manual = false, allowCreditor = false, recovery = false } = {}) {
  if (!uid) throw new HttpsError("unauthenticated", "Sign in to record an expense.");
  if (recovery && !isId(request?.[SUBMITTER_ID]))
    throw new HttpsError("invalid-argument", "A receipt submitter is required.");
  let payload = request;
  // Older receipt clients omit this field. New clients bind the request to the queued owner.
  if (!manual && request && Object.hasOwn(request, SUBMITTER_ID)) {
    const { [SUBMITTER_ID]: submitter, ...fields } = request;
    if (!isId(submitter)) throw new HttpsError("invalid-argument", "Invalid submitter.");
    // The original account can still retry, so report a retryable session failure.
    if (submitter !== uid)
      throw new HttpsError("aborted", "The receipt was queued by another account.");
    payload = fields;
  }
  const expense = parseExpense(payload);
  if (!expense || expense.id.startsWith(MANUAL_DEBT_PREFIX) !== manual)
    throw new HttpsError("invalid-argument", "Invalid expense.");
  if (recovery && expense.paidBy === uid)
    throw new HttpsError("invalid-argument", "Use a direct expense for your own receipt.");
  if (manual && !isOwnManualDebt(expense, uid, allowCreditor)) {
    throw new HttpsError("permission-denied", "Record only a debt between you and another member.");
  }
  const household = db.collection(HOUSEHOLDS).doc(expense.householdId);
  const document = household.collection(EXPENSES).doc(expense.id);
  // Bind one submitter's stable operation to one household, including across scope switches.
  const user = db.collection(USERS).doc(uid);
  const operation = user.collection(EXPENSE_SUBMISSIONS).doc(expense.id);
  const revision = household.collection(FINANCE_METADATA).doc(SETTLEMENT_REVISION);
  const rejection = await db.runTransaction(async (transaction) => {
    try {
      const parent = (await transaction.get(household)).data();
      if (parent?.type !== SHARED_FRIDGE_TYPE || !Array.isArray(parent.memberIds) ||
          !parent.memberIds.includes(uid)) {
        throw new HttpsError("permission-denied", "Shared household membership is required.");
      }
      const previous = (await transaction.get(operation)).data();
      if (!manual && (await transaction.get(user.collection(RECEIPT_DELETIONS).doc(expense.id))).exists)
        throw new HttpsError("failed-precondition", "Receipt was deleted.");
      const existing = (await transaction.get(document)).data();
      if (previous || existing) {
        if (previous?.householdId !== expense.householdId || previous.inventoryOnly === true ||
            !existing || (!recovery && !sameExpense(existing, expense))) {
          throw new HttpsError("already-exists", "Expense ID is already in use.");
        }
        // Historical payer/participants may have left; only the retrying caller must be current.
        return;
      }
      if ((await transaction.get(household.collection(EXPENSE_SUBMISSIONS).doc(expense.id))).data())
        throw new HttpsError("already-exists", "Receipt charge must be restored by correction.");
      if (manual && (await transaction.get(household.collection(MANUAL_DEBT_DELETIONS).doc(expense.id))).exists)
        throw new HttpsError("already-exists", "This debt ID was deleted.");
      if (![expense.paidBy, ...Object.keys(expense.shares)].every((id) =>
        parent.memberIds.includes(id))) {
        throw new HttpsError("permission-denied", "Payer and participants must be current members.");
      }
      if (!manual) {
        const inventory = await transaction.get(user.collection(INVENTORY_SUBMISSIONS).doc(expense.id));
        const receipt = inventory.data();
        const hasRows = Array.isArray(receipt?.rows) && receipt.rows.length > 0;
        // Recovery is limited to an inventory-confirmed receipt owned by this caller.
        if ((recovery && (!hasRows || receipt.id !== expense.id)) ||
            (hasRows && (receipt.ownerId !== uid || receipt.householdId !== expense.householdId ||
             sharedSubtotal(receipt.rows) !== expense.totalAmountCents)))
          throw new HttpsError("failed-precondition", "Expense does not match the shared receipt rows.");
        if (recovery) {
          const cutoff = (await transaction.get(db.doc(RECOVERY_CONFIG))).data()?.[INVENTORY_CUTOFF];
          if (typeof cutoff !== "bigint" || cutoff <= 0n)
            throw new HttpsError("aborted", "Receipt recovery has not been configured.");
          // Firestore sets createTime. A client cannot backdate a marker to bypass the cutoff.
          if (!inventory.createTime || inventory.createTime.toMillis() >= cutoff)
            throw new HttpsError("failed-precondition", "Receipt inventory was created after the recovery cutoff.");
        }
      }
      // Share settlement's contention document so concurrent new expenses/payments serialize.
      await transaction.get(revision);
      transaction.create(document, expense);
      transaction.create(operation, { householdId: expense.householdId });
      transaction.set(revision, { [LAST_EXPENSE_ID]: expense.id });
    } catch (error) {
      // Finish expected no-write rejections before releasing transaction read locks.
      if (error instanceof HttpsError) return error;
      throw error;
    }
  });
  if (rejection) throw rejection;
  return request;
}

/**
 * Records a manual debt. Current apps send the account that queued it as `submitterId`; it must be
 * the caller, so a token fetched after an account switch cannot record the debt as the other
 * party. Requests without it come from older apps, which only queued debts as the debtor.
 */
async function recordManualDebt(db, uid, request) {
  if (!request || typeof request !== "object" || Array.isArray(request) ||
      !Object.hasOwn(request, SUBMITTER_ID)) {
    return recordExpense(db, uid, request, { manual: true });
  }
  const { [SUBMITTER_ID]: submitter, ...expense } = request;
  if (uid && submitter !== uid)
    throw new HttpsError("permission-denied", "The debt was queued by another account.");
  await recordExpense(db, uid, expense, { manual: true, allowCreditor: true });
  return request;
}

function recoverLegacyReceiptExpense(db, uid, request) {
  return recordExpense(db, uid, request, { recovery: true });
}

module.exports = {
  isOwnManualDebt, recordExpense, recordManualDebt, recoverLegacyReceiptExpense,
  parseExpense, sameExpense, sharedSubtotal,
};
