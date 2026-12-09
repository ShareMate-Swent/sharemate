// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { HttpsError } = require("firebase-functions/v2/https");
const { isOwnManualDebt, parseExpense, sameExpense } = require("./expenses");
const {
  USERS, HOUSEHOLDS, EXPENSES, EXPENSE_SUBMISSIONS, FINANCE_METADATA, SETTLEMENT_REVISION,
  SETTLEMENTS, SHARED_FRIDGE_TYPE, MANUAL_DEBT_PREFIX, MANUAL_DEBT_CORRECTIONS,
  LAST_MANUAL_DEBT_CORRECTION, MANUAL_DEBT_DELETIONS, LATEST_SETTLEMENT, RECORDED_AT, CREATED_AT, isId,
} = require("./finance-common");

const AT_OR_AFTER = ">=";
const FIRST_MATCH = 1;
const PRECONDITION_FAILED = "failed-precondition";
const LATER_PAYMENT_MESSAGE = "A payment was recorded after this debt.";
const REQUEST_FIELDS = ["operationId", "original", "replacement"];
/**
 * A manual debt [uid] may change: as its single debtor, or as its creditor. Only the account that
 * recorded it holds its submission marker, which the transaction checks.
 */
const isOwnDebt = (debt, uid) => debt && debt.id.startsWith(MANUAL_DEBT_PREFIX) &&
  isOwnManualDebt(debt, uid, true);

async function changeManualDebt(db, uid, request) {
  if (!uid) throw new HttpsError("unauthenticated", "Sign in to change a debt.");
  const original = parseExpense(request?.original);
  const replacement = parseExpense(request?.replacement);
  const operationId = request?.operationId;
  if (!request || Object.keys(request).length !== REQUEST_FIELDS.length ||
      !REQUEST_FIELDS.every((field) => Object.hasOwn(request, field)) || !isId(operationId) ||
      !isOwnDebt(original, uid) || (request.replacement !== null &&
        (!isOwnDebt(replacement, uid) || replacement.id !== original.id ||
          replacement.householdId !== original.householdId ||
          // The recorder keeps their side: a debtor cannot become the creditor, or the reverse.
          (replacement.paidBy === uid) !== (original.paidBy === uid)))) {
    throw new HttpsError("invalid-argument", "Invalid debt change.");
  }

  const home = db.collection(HOUSEHOLDS).doc(original.householdId);
  const user = db.collection(USERS).doc(uid);
  const document = home.collection(EXPENSES).doc(original.id);
  const submission = user.collection(EXPENSE_SUBMISSIONS).doc(original.id);
  const operation = user.collection(MANUAL_DEBT_CORRECTIONS).doc(operationId);
  const revision = home.collection(FINANCE_METADATA).doc(SETTLEMENT_REVISION);
  const latestSettlement = home.collection(FINANCE_METADATA).doc(LATEST_SETTLEMENT);
  const settlements = home.collection(SETTLEMENTS);
  const rejection = await db.runTransaction(async (tx) => {
    try {
      // An exact replay only acknowledges this same account's completed operation.
      const previous = (await tx.get(operation)).data();
      if (previous && sameExpense(previous.original, original) &&
          (replacement ? previous.replacement && sameExpense(previous.replacement, replacement)
            : previous.replacement === null)) return;
      const parent = (await tx.get(home)).data();
      const marker = await tx.get(submission);
      if (parent?.type !== SHARED_FRIDGE_TYPE || !Array.isArray(parent.memberIds) ||
          !parent.memberIds.includes(uid) || marker.get("householdId") !== home.id) {
        throw new HttpsError("permission-denied", "Only the member who recorded this debt can change it.");
      }
      if (previous) throw new HttpsError("already-exists", "Change ID is already in use.");
      if (replacement && ![replacement.paidBy, ...Object.keys(replacement.shares)].every((id) =>
        parent.memberIds.includes(id))) {
        throw new HttpsError("permission-denied", "The new members must be current members.");
      }

      await tx.get(revision);
      const current = await tx.get(document);
      if (!current.exists || !sameExpense(current.data(), original)) {
        throw new HttpsError("failed-precondition", "The debt has changed.");
      }
      // recordExpense creates the marker and the debt in one commit, and in-place edits keep the
      // debt's creation time. A marker left by a deleted debt with the same ID never matches.
      if (!marker.createTime.isEqual(current.createTime)) {
        throw new HttpsError("permission-denied", "Only the member who recorded this debt can change it.");
      }
      // A later payment can depend on any earlier expense. Creation time survives in-place edits.
      // Direct settlements leave the legacy callable marker untouched.
      const directPayments = await tx.get(settlements
        .where(CREATED_AT, AT_OR_AFTER, current.createTime).limit(FIRST_MATCH));
      if (!directPayments.empty) {
        throw new HttpsError(PRECONDITION_FAILED, LATER_PAYMENT_MESSAGE);
      }
      const latest = await tx.get(latestSettlement);
      let recordedAt = latest.get(RECORDED_AT);
      if (!latest.exists) {
        // Backfill once for households with payments made before tracking the latest timestamp.
        const history = await tx.get(settlements);
        recordedAt = history.docs.reduce((last, payment) =>
          !last || payment.createTime.valueOf() > last.valueOf() ? payment.createTime : last, null);
        tx.set(latestSettlement, { [RECORDED_AT]: recordedAt });
      }
      if (recordedAt && recordedAt.valueOf() >= current.createTime.valueOf()) {
        throw new HttpsError(PRECONDITION_FAILED, LATER_PAYMENT_MESSAGE);
      }

      if (replacement) tx.set(document, replacement);
      else {
        tx.delete(document);
        // Reserve the ID so no member can record a new debt that an old marker would match.
        tx.set(home.collection(MANUAL_DEBT_DELETIONS).doc(original.id), { deletedBy: uid });
      }
      // Retain the original submission marker so a delayed create cannot resurrect a deleted debt.
      tx.create(operation, { original, replacement });
      tx.set(revision, { [LAST_MANUAL_DEBT_CORRECTION]: operationId });
    } catch (error) {
      if (error instanceof HttpsError) return error;
      throw error;
    }
  });
  if (rejection) throw rejection;
  return { operationId };
}

module.exports = { changeManualDebt };
