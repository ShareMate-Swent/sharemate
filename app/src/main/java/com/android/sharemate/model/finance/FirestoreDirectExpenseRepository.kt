package com.android.sharemate.model.finance

import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.serverConfirmation
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

/**
 * Uses the ledger rules to enforce create-only writes. Each submission includes a fresh server
 * timestamp, while updates must preserve the original timestamp.
 */
class FirestoreDirectExpenseRepository(private val firestore: FirebaseFirestore) :
    DirectExpenseRepository, ExpenseChangesRepository {
  private val recoveryMutex = Mutex()

  override fun queueNewExpense(expense: SharedExpense): ExpenseCreation.Queued {
    val payload = expense.createPayload()
    return expenseReference(expense).queueCreate(payload)
  }

  override suspend fun recoverExpense(expense: SharedExpense): ExpenseCreation =
      recoveryMutex.withLock {
        val payload = expense.createPayload()
        val reference = expenseReference(expense)
        val snapshot = reference.get(Source.DEFAULT).await()
        // Even a server read can include a pending local write.
        when {
          snapshot.metadata.hasPendingWrites() -> ExpenseCreation.Pending
          snapshot.metadata.isFromCache -> ExpenseCreation.Unconfirmed
          snapshot.exists() -> ExpenseCreation.Confirmed
          else -> reference.queueCreate(payload)
        }
      }

  override fun queueChange(expense: SharedExpense, change: ExpenseChange) =
      expenseReference(expense).update(change.payload(expense)).serverConfirmation()

  private fun ExpenseChange.payload(expense: SharedExpense): Map<String, Any> {
    require(expense.canChangeExpense(expense.paidBy))
    return when (this) {
      is ExpenseChange.Edit -> {
        val amount = totalCents ?: expense.totalAmountCents
        require(expense.voidedAt == null && amount <= FinanceAmounts.MAX_EXPENSE_CENTS)
        EqualSplit.allocate(amount, participants ?: checkNotNull(expense.participants))
        buildMap {
          if (totalCents != null && totalCents != expense.totalAmountCents)
              put(FinanceFields.TOTAL_AMOUNT_CENTS, totalCents)
          if (participants != null && participants != expense.participants?.toSet())
              put(FinanceFields.PARTICIPANTS, participants.sorted())
          require(isNotEmpty())
        }
      }
      is ExpenseChange.SetVoided -> {
        require(voided == (expense.voidedAt == null))
        mapOf(
            FinanceFields.VOIDED_AT to
                if (voided) FieldValue.serverTimestamp() else FieldValue.delete())
      }
    }
  }

  private fun expenseReference(expense: SharedExpense): DocumentReference =
      firestore
          .collection(FirestoreCollections.HOUSEHOLDS)
          .document(expense.householdId)
          .collection(FirestoreCollections.EXPENSES)
          .document(expense.id)

  private fun DocumentReference.queueCreate(payload: Map<String, Any>): ExpenseCreation.Queued =
      ExpenseCreation.Queued(set(payload).serverConfirmation())
}

internal fun SharedExpense.createPayload(): Map<String, Any> {
  require('/' !in householdId && '/' !in id) { "Expense and household IDs must be document IDs" }
  require(createdAt == null && voidedAt == null) { "An expense create must be new and active" }
  val participants = requireNotNull(participants) { "Direct expenses require participants" }
  return mapOf(
      FinanceFields.ID to id,
      FinanceFields.HOUSEHOLD_ID to householdId,
      FinanceFields.PAID_BY to paidBy,
      FinanceFields.AUTHOR_ID to checkNotNull(authorId),
      FinanceFields.TOTAL_AMOUNT_CENTS to totalAmountCents,
      FinanceFields.PARTICIPANTS to participants,
      FinanceFields.CREATED_AT to FieldValue.serverTimestamp(),
  )
}
