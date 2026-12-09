package com.android.sharemate.model.finance

import kotlinx.coroutines.Deferred

/** Creates participant-based expenses and reconciles uncertain creates by their original ID. */
interface DirectExpenseRepository {
  /**
   * Queues a new, unvoided expense under its fresh, client-generated [SharedExpense.id]. Keep the
   * original expense for recovery. The Firestore SDK owns offline replay; this call returns without
   * waiting for the server. Invalid input fails before queuing.
   */
  fun queueNewExpense(expense: SharedExpense): ExpenseCreation.Queued

  /**
   * Reconciles an uncertain attempt using the original [expense], including its ID and payload. An
   * existing server document counts as complete even if it has since changed. Only a
   * server-confirmed absence with no pending write permits queuing the original expense again. A
   * read failure propagates to the caller. Use this only for uncertain outcomes; an explicit
   * rejection from [ExpenseCreation.Queued.confirmation] is terminal.
   */
  suspend fun recoverExpense(expense: SharedExpense): ExpenseCreation
}

/** Status of the create attempt for the expense ID supplied by the caller. */
sealed interface ExpenseCreation {
  /** The SDK queued this attempt. [confirmation] returns server success or the write error. */
  data class Queued(val confirmation: Deferred<Result<Unit>>) : ExpenseCreation

  /** This client already has a pending write at this ID, including after SDK restart. */
  data object Pending : ExpenseCreation

  /** The server already has a document at this ID. Its current contents are left alone. */
  data object Confirmed : ExpenseCreation

  /** Only cached information is available. The caller can reconcile again on reconnect. */
  data object Unconfirmed : ExpenseCreation
}
