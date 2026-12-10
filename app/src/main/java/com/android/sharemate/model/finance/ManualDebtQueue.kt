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

/**
 * The debts of one submitter that the server has not finished yet.
 *
 * [legacyCount] counts work queued by an older app: it names no debt, so while it is positive no
 * change can be told apart from the debt it may touch, and every change is held back.
 */
data class PendingManualDebts(
    val debtIds: Set<String> = emptySet(),
    val legacyCount: Int = 0,
) {
  /** How many requests wait for the server. */
  val count: Int
    get() = debtIds.size + legacyCount

  /** True when a change of the debt [debtId] must wait for a pending request to finish. */
  fun blocksChangeOf(debtId: String): Boolean = legacyCount > 0 || debtId in debtIds
}

/** Accepts an offline write locally and publishes the outcome of server synchronization. */
interface ManualDebtQueue {
  /**
   * Observes what [submitterId] queued in [householdId] and the server has not finished yet.
   * Operations are independent: a refused one never blocks the others, and new ones may be queued
   * while others wait.
   */
  fun observePending(householdId: String, submitterId: String): Flow<PendingManualDebts>

  /**
   * Persists one pending operation for [submitterId], independent of the operations already queued.
   * Returning means WorkManager accepted the operation locally. The expense's shares are its
   * debtors, never the creditor (`paidBy`); the creditor may queue several debtors, a debtor only
   * their own debt. [counterpartyName] names the other members in the sync result shown to the
   * submitter.
   */
  suspend fun enqueue(expense: SharedExpense, submitterId: String, counterpartyName: String)

  /**
   * Queues an edit or deletion by [submitterId], who recorded the debt as its creditor or as its
   * single debtor and stays on that side ([ManualDebtChange.isValidFor]). [counterpartyName] names
   * the other members of the replacement, or of the original when deleting, in the sync result.
   * Fails when a change of the same debt is still pending: it is never queued twice.
   */
  suspend fun enqueueChange(change: ManualDebtChange, submitterId: String, counterpartyName: String)
}

/** A null replacement deletes the original debt. The operation ID stays stable across retries. */
data class ManualDebtChange(
    val operationId: String,
    val original: SharedExpense,
    val replacement: SharedExpense?,
)

/**
 * True when this is a manual debt that [member] could have recorded, so may change if they did: as
 * its creditor, or as its single debtor. Whether they recorded it is checked separately.
 */
internal fun SharedExpense.isManualDebtChangeableBy(member: String): Boolean =
    id.startsWith(FinanceFields.MANUAL_DEBT_ID_PREFIX) && isValidManualDebt(this, member)

/**
 * True when [submitter] may send this change: the original and any replacement are debts they can
 * change, with the same ID and household, and the replacement keeps them on the same side.
 */
internal fun ManualDebtChange.isValidFor(submitter: String): Boolean {
  if (!original.isManualDebtChangeableBy(submitter)) return false
  val replacement = replacement ?: return true
  return replacement.isManualDebtChangeableBy(submitter) &&
      replacement.id == original.id &&
      replacement.householdId == original.householdId &&
      (replacement.paidBy == submitter) == (original.paidBy == submitter)
}
