package com.android.sharemate.model.finance

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.serverConfirmation
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/**
 * Completes a journaled receipt using its original expense ID. Firestore commits the receipt marker
 * and ledger entry together; a confirmed legacy marker is also accepted on recovery.
 */
internal class FirestoreReceiptExpenseRepository(
    private val firestore: FirebaseFirestore,
    private val currentUser: () -> String?,
    private val legacy: ExpenseSubmissionRepository,
) : ExpenseSubmissionRepository by legacy {
  override suspend fun recordExpense(expense: SharedExpense, submitterId: String): SharedExpense {
    val owner = submitterId
    val lock = receiptLocks[Math.floorMod(expense.id.hashCode(), receiptLocks.size)]
    val confirmation =
        lock.withLock {
          check(currentUser() == owner)
          val reference =
              firestore
                  .collection(FirestoreCollections.HOUSEHOLDS)
                  .document(expense.householdId)
                  .collection(FirestoreCollections.EXPENSES)
                  .document(expense.id)
          val marker =
              firestore
                  .collection(FirestoreCollections.USERS)
                  .document(owner)
                  .collection(FinanceFields.EXPENSE_SUBMISSIONS)
                  .document(expense.id)
          val record = reference.get(Source.DEFAULT).await()
          val submission = marker.get(Source.DEFAULT).await()
          check(currentUser() == owner)
          check(
              !record.metadata.hasPendingWrites() &&
                  !submission.metadata.hasPendingWrites() &&
                  !record.metadata.isFromCache &&
                  !submission.metadata.isFromCache) {
                PENDING_EXPENSE_MESSAGE
              }
          if (record.exists() || submission.exists()) {
            if (submission.getString(FinanceFields.HOUSEHOLD_ID) == expense.householdId &&
                submission.getBoolean(FinanceFields.INVENTORY_ONLY) != true) {
              if (record.exists()) return expense
              // The batch may have landed between the reads. Look up the expense after the marker.
              val confirmedRecord = reference.get(Source.SERVER).await()
              check(currentUser() == owner)
              check(
                  !confirmedRecord.metadata.hasPendingWrites() &&
                      !confirmedRecord.metadata.isFromCache) {
                    PENDING_EXPENSE_MESSAGE
                  }
              if (confirmedRecord.exists()) return expense
            }
            throw ExpenseRejectedException(ExpenseRejectionReason.Conflict, IllegalStateException())
          }
          // Older versions allowed a journaled receipt to name another household member as payer.
          if (expense.paidBy != owner) return legacy.recordExpense(expense, owner)
          val direct =
              SharedExpense.fromParticipants(
                  expense.id,
                  expense.householdId,
                  owner,
                  expense.totalAmountCents,
                  expense.shares.keys)
          check(direct.shares == expense.shares) { ALLOCATION_CHANGED_MESSAGE }
          firestore
              .batch()
              .set(reference, direct.createPayload())
              .set(marker, mapOf(FinanceFields.HOUSEHOLD_ID to expense.householdId))
              .commit()
              .serverConfirmation()
        }
    val failure = confirmation.await().exceptionOrNull()
    if (failure != null) {
      check(currentUser() == owner)
      // Another installation may have committed this receipt after our lookup.
      val record =
          firestore
              .collection(FirestoreCollections.USERS)
              .document(owner)
              .collection(FinanceFields.EXPENSE_SUBMISSIONS)
              .document(expense.id)
      val reason = (failure as? FirebaseFirestoreException)?.code
      if (reason == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
        val accepted =
            try {
              record.get(Source.SERVER).await()
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (_: FirebaseFirestoreException) {
              null
            }
        check(currentUser() == owner)
        if (accepted?.getString(FinanceFields.HOUSEHOLD_ID) == expense.householdId &&
            !accepted.metadata.hasPendingWrites() &&
            accepted.getBoolean(FinanceFields.INVENTORY_ONLY) != true)
            return expense
      }
      throw when (reason) {
        FirebaseFirestoreException.Code.PERMISSION_DENIED ->
            ExpenseRejectedException(ExpenseRejectionReason.PermissionDenied, failure)
        FirebaseFirestoreException.Code.UNAUTHENTICATED ->
            ExpenseRejectedException(ExpenseRejectionReason.Unauthenticated, failure)
        FirebaseFirestoreException.Code.INVALID_ARGUMENT ->
            ExpenseRejectedException(ExpenseRejectionReason.Invalid, failure)
        else -> failure
      }
    }
    return expense
  }

  private companion object {
    const val RECEIPT_LOCK_COUNT = 32
    const val PENDING_EXPENSE_MESSAGE = "Receipt expense outcome is pending"
    const val ALLOCATION_CHANGED_MESSAGE = "Receipt allocation changed during migration"
    val receiptLocks = Array(RECEIPT_LOCK_COUNT) { Mutex() }
  }
}
