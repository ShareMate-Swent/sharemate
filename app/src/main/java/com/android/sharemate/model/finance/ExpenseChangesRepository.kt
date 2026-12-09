package com.android.sharemate.model.finance

import kotlinx.coroutines.Deferred

/** Queues ledger changes locally and reports the server result separately. */
interface ExpenseChangesRepository {
  /**
   * Updates only the fields [change] owns. Firestore enforces payer and membership permissions and
   * rolls the local snapshot back on rejection. Cancelling the observer leaves the SDK write
   * queued.
   */
  fun queueChange(expense: SharedExpense, change: ExpenseChange): Deferred<Result<Unit>>
}

/** A payer's correction to a participant-based expense. */
sealed interface ExpenseChange {
  /** Updates only the supplied fields. A null field leaves the ledger value untouched. */
  data class Edit(val totalCents: Long? = null, val participants: Set<String>? = null) :
      ExpenseChange

  /** Excludes an active expense from balances, or restores a voided expense. */
  data class SetVoided(val voided: Boolean) : ExpenseChange
}

/** Legacy records have no trusted direct-write author and remain outside these controls. */
internal fun SharedExpense.canChangeExpense(userId: String): Boolean =
    paidBy == userId &&
        authorId == userId &&
        participants != null &&
        createdAt != null &&
        !id.startsWith(FinanceFields.MANUAL_DEBT_ID_PREFIX)
