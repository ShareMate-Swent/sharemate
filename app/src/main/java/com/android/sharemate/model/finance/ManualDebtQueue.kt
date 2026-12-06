// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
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

/** Which side of a manual debt the signed-in member is on. */
enum class ManualDebtDirection {
  /** The signed-in member owes the chosen member. */
  I_OWE,
  /** The chosen members owe the signed-in member, who splits the total equally between them. */
  OWED_TO_ME,
}

/** Accepts an offline write locally and publishes the outcome of server synchronization. */
interface ManualDebtQueue {
  /** Observes the current submission of [submitterId] in [householdId]. */
  fun observe(householdId: String, submitterId: String): Flow<ManualDebtStatus>

  /**
   * Persists a single pending operation for [submitterId]. Returning means WorkManager accepted the
   * operation locally. The expense's shares are its debtors, never the creditor (`paidBy`); the
   * creditor may queue several debtors, a debtor only their own debt. [counterpartyName] names the
   * other members in the sync result shown to the submitter.
   */
  suspend fun enqueue(expense: SharedExpense, submitterId: String, counterpartyName: String)

  /**
   * Queues an edit or deletion by the debt's only debtor. [creditorName] names the creditor of the
   * replacement, or of the original when deleting, in the sync result.
   */
  suspend fun enqueueChange(change: ManualDebtChange, creditorName: String)
}

/** A null replacement deletes the original debt. The operation ID stays stable across retries. */
data class ManualDebtChange(
    val operationId: String,
    val original: SharedExpense,
    val replacement: SharedExpense?,
)

/** Checks the single-debtor manual debt schema that the debtor may still edit or delete. */
internal fun SharedExpense.isManualDebtOf(debtor: String): Boolean =
    id.startsWith(FinanceFields.MANUAL_DEBT_ID_PREFIX) &&
        paidBy != debtor &&
        shares.size == 1 &&
        shares[debtor] == totalAmountCents
