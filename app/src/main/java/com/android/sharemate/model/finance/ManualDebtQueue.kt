// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import kotlinx.coroutines.flow.Flow

/** Durable submission state for one account in one shared household. */
enum class ManualDebtStatus {
  IDLE,
  SAVING,
  PENDING,
  RECORDED,
  FAILED,
}

/** Accepts an offline write locally and publishes the outcome of server synchronization. */
interface ManualDebtQueue {
  /** Observes the current submission for this specific account and household. */
  fun observe(householdId: String, debtorId: String): Flow<ManualDebtStatus>

  /**
   * Persists a single pending operation. Returning means WorkManager accepted the operation
   * locally. The expense must have a distinct creditor and one share for the debtor.
   */
  suspend fun enqueue(expense: SharedExpense, creditorName: String = expense.paidBy)

  /** Queues an edit or deletion for synchronization with the authoritative ledger. */
  suspend fun enqueueChange(change: ManualDebtChange, creditorName: String)
}

/** A null replacement deletes the original debt. The operation ID stays stable across retries. */
data class ManualDebtChange(
    val operationId: String,
    val original: SharedExpense,
    val replacement: SharedExpense?,
)

/** Checks the manual debt schema used by both the ledger list and the queue. */
internal fun SharedExpense.isManualDebtOf(debtor: String): Boolean =
    id.startsWith(FinanceFields.MANUAL_DEBT_ID_PREFIX) &&
        paidBy != debtor &&
        shares.size == 1 &&
        shares[debtor] == totalAmountCents
