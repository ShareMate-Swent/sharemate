// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
const { HttpsError } = require("firebase-functions/v2/https");
const { Timestamp } = require("firebase-admin/firestore");
const { createHash } = require("node:crypto");
const { parseExpense, sameExpense, sharedSubtotal } = require("./expenses");
const { EXPENSES, EXPENSE_SUBMISSIONS, FINANCE_METADATA, HOUSEHOLDS, INCLUDED_IN_EXPENSE,
  INVENTORY_SUBMISSIONS, ITEMS, LAST_RECEIPT_CORRECTION, MANUAL_DEBT_PREFIX, RECEIPT_BACKUPS,
  RECEIPT_CORRECTIONS, RECEIPT_ITEM_LINKS, SETTLEMENT_REVISION, USERS, isId } = require("./finance-common");

const ROW_KEYS = ["id", "name", "priceCents", "quantity"];
const CATEGORY = "category", EXPIRATION_DATE = "expirationDate";
// Keep in sync with ItemCategory and hasValidItemCategory in firestore.rules.
const ITEM_CATEGORIES = new Set(["FRUITS", "VEGETABLES", "DAIRY", "MEAT_FISH", "DRINKS", "PANTRY", "FROZEN", "OTHER"]);
// An expiration date is a calendar day, `YYYY-MM-DD`, stored on the item as midnight UTC.
const isDay = value => typeof value === "string" && /^[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value) &&
  new Date(`${value}T00:00:00Z`).toISOString().startsWith(value);
const dayTimestamp = value => value ? Timestamp.fromDate(new Date(`${value}T00:00:00Z`)) : null;
// The optional row fields are left out when unset, so older clients' payloads stay valid.
function hasRowFields(row) {
  if (!row) return false;
  const keys = Object.keys(row);
  return ROW_KEYS.every(key => keys.includes(key)) &&
    keys.every(key => ROW_KEYS.includes(key) || [INCLUDED_IN_EXPENSE, CATEGORY, EXPIRATION_DATE].includes(key)) &&
    (!Object.hasOwn(row, INCLUDED_IN_EXPENSE) || typeof row[INCLUDED_IN_EXPENSE] === "boolean") &&
    (!Object.hasOwn(row, CATEGORY) || ITEM_CATEGORIES.has(row[CATEGORY])) &&
    (!Object.hasOwn(row, EXPIRATION_DATE) || isDay(row[EXPIRATION_DATE]));
}
// The private marker keeps only what its other readers compare; the backup keeps every field.
const markerRow = ({ [CATEGORY]: _category, [EXPIRATION_DATE]: _expirationDate, ...row }) => row;
const sameDetail = (a, b, key) => (a[key] ?? null) === (b[key] ?? null);

function rows(input) {
  if (!Array.isArray(input) || input.length < 1 || input.length > 100) return null;
  const ids = new Set();
  const result = [];
  for (const row of input) {
    if (!hasRowFields(row) ||
        !isId(row.id) || row.id.length > 1000 || ids.has(row.id) ||
        typeof row.name !== "string" || !row.name.trim() || [...row.name].length > 80 ||
        !Number.isInteger(row.quantity) || row.quantity < 1 || row.quantity > 9999 ||
        (row.priceCents !== null && (typeof row.priceCents !== "string" || !/^(0|[1-9][0-9]{0,8})$/.test(row.priceCents)))) return null;
    ids.add(row.id);
    const { [INCLUDED_IN_EXPENSE]: includedInExpense, ...fields } = row;
    result.push({
      ...fields, quantity: BigInt(row.quantity), priceCents: row.priceCents === null ? null : BigInt(row.priceCents),
      ...(includedInExpense === false ? { [INCLUDED_IN_EXPENSE]: false } : {}),
    });
  }
  return result;
}
const sameRows = (a, b) => Array.isArray(a) && a.length === b.length && a.every((r, i) =>
  hasRowFields(r) && r.id === b[i].id && r.name === b[i].name &&
  r.quantity === b[i].quantity && r.priceCents === b[i].priceCents &&
  (r[INCLUDED_IN_EXPENSE] ?? true) === (b[i][INCLUDED_IN_EXPENSE] ?? true));
// Compare the current direct ledger to the submitted receipt allocation.
function sameReceiptExpense(ledger, expense) {
  if (!Array.isArray(ledger.participants)) return sameExpense(ledger, expense);
  const ids = [...ledger.participants].sort();
  if (ids.length === 0) return false;
  const count = BigInt(ids.length);
  const shares = Object.fromEntries(ids.map((id, index) => [
    id, ledger.totalAmountCents / count + (BigInt(index) < ledger.totalAmountCents % count ? 1n : 0n),
  ]));
  const { id, householdId, paidBy, totalAmountCents } = ledger;
  return sameExpense({ id, householdId, paidBy, totalAmountCents, shares }, expense);
}
// Receipt metadata can be edited independently after the payer adjusts the ledger.
function matchesSavedAllocation(backup, expense) {
  if (!backup?.submission || !expense) return false;
  try {
    const saved = JSON.parse(backup.submission).expense;
    const allocation = parseExpense({
      id: expense.id, householdId: expense.householdId, paidBy: saved.paidBy,
      totalAmountCents: String(saved.totalAmountCents),
      shares: Object.fromEntries(Object.entries(saved.shares).map(([id, cents]) => [id, String(cents)])),
    });
    return allocation !== null && sameExpense(allocation, expense);
  } catch {
    return false;
  }
}
const stable = value => Array.isArray(value) ? value.map(stable) : value && typeof value === "object"
  ? Object.fromEntries(Object.keys(value).sort().map(k => [k, stable(value[k])])) : value;

async function correctReceipt(db, uid, request) {
  if (!uid) throw new HttpsError("unauthenticated", "Sign in first.");
  const ownerId = request?.ownerId ?? uid;
  const inventoryOnly = request?.expense === null;
  const expectedKeys = inventoryOnly
    ? "expense,operationId,originalExpense,originalRows,originalTitle,receipt,rows,title"
    : "expense,operationId,originalExpense,originalRows,originalTitle,rows,title";
  if (!isId(ownerId) || !request || Object.keys(request).filter(k => k !== 'ownerId' && k !== 'originalRevision').sort().join() !== expectedKeys ||
      !isId(request.operationId) || request.operationId.length > 128 || typeof request.title !== "string" || [...request.title].length > 80 ||
      typeof request.originalTitle !== "string" || [...request.originalTitle].length > 80)
    throw new HttpsError("invalid-argument", "Invalid correction.");
  const originalRevision = request.originalRevision ?? 0;
  if (!Number.isSafeInteger(originalRevision) || originalRevision < 0 || originalRevision >= Number.MAX_SAFE_INTEGER)
    throw new HttpsError("invalid-argument", "Invalid receipt revision.");
  const expense = inventoryOnly ? null : parseExpense(request.expense);
  const identity = inventoryOnly ? request.receipt : expense;
  const { id, householdId } = identity ?? {};
  const originalExpense = request.originalExpense === null ? null : parseExpense(request.originalExpense);
  const original = rows(request.originalRows), revised = rows(request.rows);
  if (!isId(id) || id.startsWith(MANUAL_DEBT_PREFIX) || id.length > 128 || !isId(householdId) || !original || !revised ||
      (inventoryOnly && Object.keys(identity).sort().join() !== "householdId,id") ||
      (request.originalExpense !== null && !originalExpense) ||
      (originalExpense && (originalExpense.id !== id || originalExpense.householdId !== householdId)) ||
      (!inventoryOnly && sharedSubtotal(revised) !== expense.totalAmountCents))
    throw new HttpsError("invalid-argument", "Invalid correction.");
  const hash = createHash("sha256").update(JSON.stringify(stable(request))).digest("hex");
  const home = db.collection(HOUSEHOLDS).doc(householdId);
  const user = db.collection(USERS).doc(ownerId);
  const operation = db.collection(USERS).doc(uid).collection(RECEIPT_CORRECTIONS).doc(request.operationId);
  const marker = user.collection(INVENTORY_SUBMISSIONS).doc(id);
  const linksRef = user.collection(RECEIPT_ITEM_LINKS).doc(id);
  const expenseRef = home.collection(EXPENSES).doc(id);
  const expenseMarker = user.collection(EXPENSE_SUBMISSIONS).doc(id);
  const revision = home.collection(FINANCE_METADATA).doc(SETTLEMENT_REVISION);
  const backupRef = user.collection(RECEIPT_BACKUPS).doc(id);
  const rejection = await db.runTransaction(async tx => {
    try {
      const household = (await tx.get(home)).data();
      const privateReceipt = household?.type === 'PRIVATE';
      if (!Array.isArray(household?.memberIds) || !household.memberIds.includes(uid) ||
          (privateReceipt ? (household.type !== 'PRIVATE' || household.createdBy !== uid || ownerId !== uid)
              : household.type !== 'SHARED'))
        throw new HttpsError("permission-denied", "Household membership required.");
      if (privateReceipt ? (!inventoryOnly || originalExpense !== null || revised.some(r => r.priceCents === null))
          : (inventoryOnly && revised.some(r => r[INCLUDED_IN_EXPENSE] !== false)))
        throw new HttpsError("invalid-argument", "Invalid correction.");
      const prior = (await tx.get(operation)).data();
      if (prior) {
        if (prior.hash !== hash) throw new HttpsError("already-exists", "Correction identity already used.");
        return;
      }
      if (expense && ![expense.paidBy, ...Object.keys(expense.shares)].every(id => household.memberIds.includes(id)))
        throw new HttpsError("permission-denied", "Select current household members.");
      const current = (await tx.get(marker)).data();
      const ledger = (await tx.get(expenseRef)).data();
      const ownership = (await tx.get(expenseMarker)).data();
      const backup = (await tx.get(backupRef)).data();
      if (backup && (backup.ownerId !== ownerId || backup.householdId !== householdId))
        throw new HttpsError('permission-denied', 'Receipt ownership mismatch.');
      if (privateReceipt && (ledger || ownership))
        throw new HttpsError('failed-precondition', 'Private receipt has a shared expense.');
      const directLedger = Array.isArray(ledger?.participants);
      const updatesAllocation = Boolean(expense) !== Boolean(originalExpense) ||
        (expense && originalExpense && !sameExpense(expense, originalExpense));
      if (directLedger && updatesAllocation &&
          (uid !== ledger.paidBy || ledger.voidedAt || (expense && expense.paidBy !== ledger.paidBy)))
        throw new HttpsError("permission-denied", "Only the payer can change an active expense.");
      const currentAllocation = ledger && originalExpense && sameReceiptExpense(ledger, originalExpense);
      const receiptOnly = directLedger && !updatesAllocation && matchesSavedAllocation(backup, originalExpense);
      const removedExpense = ownership?.householdId === householdId && ownership.inventoryOnly === true;
      const sharedInventoryOnly = removedExpense && backup?.draft === false &&
        original.every(r => r[INCLUDED_IN_EXPENSE] === false);
      if (!current || current.ownerId !== ownerId || current.householdId !== householdId || current.id !== id ||
          (ownerId !== uid && (!ledger || !ownership) && !sharedInventoryOnly) ||
          !sameRows(current.rows, original) ||
          (ledger && ((!currentAllocation && !receiptOnly) || ownership?.householdId !== householdId)) ||
          (!ledger && ownership && (!removedExpense || originalExpense)))
        throw new HttpsError("failed-precondition", "Receipt changed or is still syncing. Refresh and retry.");
      if (inventoryOnly && (ledger || originalExpense) && uid !== current.ownerId)
        throw new HttpsError("permission-denied", "Only the receipt owner can remove its shared expense.");
      if (removedExpense && expense && uid !== current.ownerId)
        throw new HttpsError("permission-denied", "Only the receipt owner can restore its shared expense.");
      const storedReceipt = (await tx.get(linksRef)).data();
      const storedLinks = storedReceipt?.links;
      const oldLinks = new Map(original.map((row, i) => [row.id, storedLinks && Object.hasOwn(storedLinks, row.id) ? storedLinks[row.id] : `${id}_${i}`]));
      const existingItems = new Map();
      for (const [rowId, itemId] of oldLinks) {
        const ref = db.collection(ITEMS).doc(itemId);
        existingItems.set(rowId, { ref, data: (await tx.get(ref)).data() });
      }
      if (!privateReceipt) await tx.get(revision);
      if ((storedReceipt?.title ?? backup?.title ?? "") !== request.originalTitle)
        throw new HttpsError("failed-precondition", "Receipt title changed. Refresh and retry.");
      if (BigInt(storedReceipt?.revision ?? backup?.revision ?? 0) !== BigInt(originalRevision))
        throw new HttpsError("failed-precondition", "Receipt revision changed. Refresh and retry.");
      const nextRevision = originalRevision + 1;
      const authorizeItem = item => {
        if (item && item.ownerId !== uid && item.sharing !== "SHARED")
          throw new HttpsError("permission-denied", "Only the owner can modify a personal item.");
      };
      const writes = [], nextLinks = {};
      for (let i = 0; i < revised.length; i++) {
        const row = revised[i], before = original.find(r => r.id === row.id), stored = existingItems.get(row.id);
        const itemId = oldLinks.get(row.id) ?? `${id}_edit_${request.operationId}_${i}`;
        Object.defineProperty(nextLinks, row.id, { value: itemId, enumerable: true });
        if (!before) {
          writes.push(() => tx.create(db.collection(ITEMS).doc(itemId), { id: itemId, name: row.name, quantity: row.quantity,
            ownerId, householdId, sharing: privateReceipt ? "PERSONAL" : "SHARED", status: "ACTIVE",
            expirationDate: dayTimestamp(row[EXPIRATION_DATE]), category: row[CATEGORY] ?? null, image: null }));
        } else if (row.name !== before.name || row.quantity !== before.quantity ||
            !sameDetail(row, before, CATEGORY) || !sameDetail(row, before, EXPIRATION_DATE)) {
          authorizeItem(stored.data);
          if (!stored.data || stored.data.ownerId !== ownerId || stored.data.householdId !== householdId || stored.data.status !== "ACTIVE")
            throw new HttpsError("failed-precondition", "This fridge item is no longer editable.");
          const quantity = stored.data.quantity + row.quantity - before.quantity;
          if (quantity < 1n || quantity > 9999n) throw new HttpsError("failed-precondition", "Fridge quantity changed. Review it first.");
          // Only what the correction changed, so a fridge edit of another field is kept.
          writes.push(() => tx.update(stored.ref, { quantity, ...(row.name !== before.name && { name: row.name }),
            ...(!sameDetail(row, before, CATEGORY) && { category: row[CATEGORY] ?? null }),
            ...(!sameDetail(row, before, EXPIRATION_DATE) && { expirationDate: dayTimestamp(row[EXPIRATION_DATE]) }) }));
        }
      }
      for (const row of original.filter(r => !revised.some(next => next.id === r.id))) {
        const stored = existingItems.get(row.id);
        if (stored.data && (stored.data.ownerId !== ownerId || stored.data.householdId !== householdId))
          throw new HttpsError("permission-denied", "Fridge item ownership changed.");
        authorizeItem(stored.data);
        if (stored.data) writes.push(() => tx.delete(stored.ref));
      }
      let replacementExpense = expense;
      if (expense && directLedger && updatesAllocation) {
        const { id, householdId, paidBy, totalAmountCents } = expense;
        replacementExpense = { id, householdId, paidBy, totalAmountCents,
          authorId: ledger.authorId, participants: Object.keys(expense.shares).sort(), createdAt: ledger.createdAt,
          ...(ledger.voidedAt && { voidedAt: ledger.voidedAt }) };
        if (!sameReceiptExpense(replacementExpense, expense))
          throw new HttpsError("invalid-argument", "Invalid participant allocation.");
      }
      writes.forEach(write => write());
      tx.set(marker, { id, ownerId, householdId, rows: revised.map(markerRow) });
      tx.set(linksRef, { links: nextLinks, title: request.title, revision: nextRevision });
      if (expense) {
        if (!directLedger || updatesAllocation) tx.set(expenseRef, replacementExpense);
        tx.set(expenseMarker, { householdId });
      } else if (ledger || originalExpense) {
        if (ledger) tx.delete(expenseRef);
        tx.set(expenseMarker, { householdId, inventoryOnly: true });
        // Reserve the ID across all household submitters; only a correction can restore the charge.
        tx.set(home.collection(EXPENSE_SUBMISSIONS).doc(id), { ownerId: current.ownerId });
      }
      if (backup) {
        const submission = { id, ownerId, householdId, rows: revised, draft: false,
          ...(privateReceipt ? { sharing: 'PERSONAL' } : { inventoryConfirmed: true }) };
        if (expense) {
          const { paidBy, totalAmountCents, shares } = expense;
          submission.expense = { paidBy, totalAmountCents, shares };
          submission.expenseProgress = "CONFIRMED";
        }
        tx.set(backupRef, { ...backup, title: request.title, revision: nextRevision,
          submission: JSON.stringify(submission, (_, value) => typeof value === 'bigint' ? Number(value) : value) });
      }
      if (!privateReceipt) tx.set(revision, { [LAST_RECEIPT_CORRECTION]: request.operationId });
      tx.create(operation, { hash });
    } catch (error) { if (error instanceof HttpsError) return error; throw error; }
  });
  if (rejection) throw rejection;
  return { operationId: request.operationId };
}
module.exports = { correctReceipt };
