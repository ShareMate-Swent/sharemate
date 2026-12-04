// Co-authored-by: OpenAI Codex <noreply@openai.com>
const { HttpsError } = require('firebase-functions/v2/https');
const { EXPENSES, EXPENSE_SUBMISSIONS, FINANCE_METADATA, HOUSEHOLDS, INVENTORY_SUBMISSIONS, ITEMS,
  LAST_RECEIPT_DELETION, MANUAL_DEBT_PREFIX, RECEIPT_BACKUPS, RECEIPT_DELETIONS, RECEIPT_ITEM_LINKS,
  SETTLEMENT_REVISION, USERS, isId } = require('./finance-common');

/** Delete only the authenticated owner's receipt and its explicitly linked records. */
async function deleteReceipt(db, uid, request, deletePhoto = async () => {}) {
  if (!uid) throw new HttpsError('unauthenticated', 'Sign in first.');
  if (!request || Object.keys(request).sort().join() !== 'householdId,id' ||
      !isId(request.id) || request.id.startsWith(MANUAL_DEBT_PREFIX) || !isId(request.householdId)) {
    throw new HttpsError('invalid-argument', 'Invalid receipt.');
  }
  const user = db.collection(USERS).doc(uid);
  const home = db.collection(HOUSEHOLDS).doc(request.householdId);
  const marker = user.collection(INVENTORY_SUBMISSIONS).doc(request.id);
  const links = user.collection(RECEIPT_ITEM_LINKS).doc(request.id);
  const expenseMarker = user.collection(EXPENSE_SUBMISSIONS).doc(request.id);
  const expense = home.collection(EXPENSES).doc(request.id);
  const tombstone = user.collection(RECEIPT_DELETIONS).doc(request.id);
  const backupRef = user.collection(RECEIPT_BACKUPS).doc(request.id);
  await db.runTransaction(async tx => {
    const prior = (await tx.get(tombstone)).data();
    if (prior) {
      if (prior.householdId !== request.householdId)
        throw new HttpsError('permission-denied', 'Receipt ownership mismatch.');
      return;
    }
    const household = (await tx.get(home)).data();
    if (!household?.memberIds?.includes(uid))
      throw new HttpsError('permission-denied', 'Household membership required.');
    const original = (await tx.get(marker)).data();
    const ownership = (await tx.get(expenseMarker)).data();
    const ledger = (await tx.get(expense)).data();
    const mapping = (await tx.get(links)).data()?.links;
    const backup = (await tx.get(backupRef)).data();
    if (backup && (backup.ownerId !== uid || backup.householdId !== request.householdId))
      throw new HttpsError('permission-denied', 'Receipt ownership mismatch.');
    // Local-only previews have no server records. Never touch another owner's ledger.
    if (!original && !ownership && !ledger && !mapping) {
      tx.delete(backupRef);
      tx.create(tombstone, { householdId: request.householdId });
      return;
    }
    if (!original || original.ownerId !== uid || original.householdId !== request.householdId ||
        original.id !== request.id || !Array.isArray(original.rows) || original.rows.length > 100 ||
        (ledger && ownership?.householdId !== request.householdId))
      throw new HttpsError('failed-precondition', 'Receipt is unavailable or still syncing.');
    const items = [];
    for (const [index, row] of original.rows.entries()) {
      const itemId = mapping && Object.hasOwn(mapping, row.id) ? mapping[row.id] : `${request.id}_${index}`;
      if (!isId(itemId)) throw new HttpsError('failed-precondition', 'Invalid receipt link.');
      const ref = db.collection(ITEMS).doc(itemId);
      const item = (await tx.get(ref)).data();
      if (item && (item.ownerId !== uid || item.householdId !== request.householdId))
        throw new HttpsError('permission-denied', 'Item ownership changed.');
      if (item) items.push(ref);
    }
    items.forEach(ref => tx.delete(ref));
    tx.delete(expense);
    tx.delete(expenseMarker);
    tx.delete(links);
    tx.delete(marker);
    tx.delete(backupRef);
    tx.set(home.collection(FINANCE_METADATA).doc(SETTLEMENT_REVISION), { [LAST_RECEIPT_DELETION]: request.id });
    tx.create(tombstone, { householdId: request.householdId });
  });
  await deletePhoto(`receiptPhotos/${request.householdId}/${uid}/${request.id}.jpg`);
  return { id: request.id };
}
module.exports = { deleteReceipt };
