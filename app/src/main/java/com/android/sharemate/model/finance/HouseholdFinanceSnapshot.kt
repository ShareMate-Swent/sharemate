// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import java.util.Collections

/**
 * A coherent household ledger; records belong to this household and IDs are unique per kind.
 * Current member identities come separately from the household repository; historical participants
 * remain in the ledger.
 */
class HouseholdFinanceSnapshot(
    val householdId: String,
    expenses: List<SharedExpense>,
    settlements: List<Settlement>,
    /** False for cached/pending data, including an empty cache whose server ledger is unknown. */
    val isSynced: Boolean = true,
    invalidRecordPaths: List<String> = emptyList(),
    pendingSettlementIds: Set<String> = emptySet(),
    /** True when an expense or settlement write contributes to provisional balances. */
    val hasPendingWrites: Boolean = pendingSettlementIds.isNotEmpty(),
    pendingExpenseIds: Set<String> = emptySet(),
) {
  val expenses: List<SharedExpense> = Collections.unmodifiableList(ArrayList(expenses))
  val settlements: List<Settlement> = Collections.unmodifiableList(ArrayList(settlements))
  /** Invalid entries excluded from balances, named as `expenses/id` or `settlements/id`. */
  val invalidRecordPaths: List<String> = Collections.unmodifiableList(ArrayList(invalidRecordPaths))

  /** Expense document IDs whose local changes the server has not acknowledged. */
  val pendingExpenseIds: Set<String> = Collections.unmodifiableSet(HashSet(pendingExpenseIds))

  /** Settlement document IDs whose local changes the server has not acknowledged. */
  val pendingSettlementIds: Set<String> = Collections.unmodifiableSet(HashSet(pendingSettlementIds))

  init {
    require(householdId.isNotBlank()) { "Household ID must not be blank" }
    require(this.expenses.all { it.householdId == householdId }) { "Expense household mismatch" }
    require(this.settlements.all { it.householdId == householdId }) {
      "Settlement household mismatch"
    }
    require(this.expenses.map { it.id }.distinct().size == this.expenses.size) {
      "Duplicate expense ID"
    }
    require(this.settlements.map { it.id }.distinct().size == this.settlements.size) {
      "Duplicate settlement ID"
    }
  }

  /**
   * This ledger without the expenses of [ids] that are still pending, as if the server had not
   * received them yet: they leave the balances until confirmed. An ID that is confirmed, or not in
   * this ledger, changes nothing, and the provisional flag only stays while another write waits.
   */
  fun withoutPendingExpenses(ids: Set<String>): HouseholdFinanceSnapshot {
    val hidden = ids.intersect(pendingExpenseIds)
    if (hidden.isEmpty()) return this
    val remaining = pendingExpenseIds - hidden
    return HouseholdFinanceSnapshot(
        householdId,
        expenses.filterNot { it.id in hidden },
        settlements,
        isSynced,
        invalidRecordPaths,
        pendingSettlementIds,
        hasPendingWrites && (remaining.isNotEmpty() || pendingSettlementIds.isNotEmpty()),
        remaining)
  }

  override fun equals(other: Any?): Boolean =
      other is HouseholdFinanceSnapshot &&
          householdId == other.householdId &&
          expenses == other.expenses &&
          settlements == other.settlements &&
          isSynced == other.isSynced &&
          invalidRecordPaths == other.invalidRecordPaths &&
          pendingExpenseIds == other.pendingExpenseIds &&
          pendingSettlementIds == other.pendingSettlementIds &&
          hasPendingWrites == other.hasPendingWrites

  override fun hashCode(): Int {
    var result = householdId.hashCode()
    result = 31 * result + expenses.hashCode()
    result = 31 * result + settlements.hashCode()
    result = 31 * result + isSynced.hashCode()
    result = 31 * result + invalidRecordPaths.hashCode()
    result = 31 * result + pendingExpenseIds.hashCode()
    result = 31 * result + pendingSettlementIds.hashCode()
    return 31 * result + hasPendingWrites.hashCode()
  }

  override fun toString(): String =
      "HouseholdFinanceSnapshot(householdId=$householdId, expenses=$expenses, " +
          "settlements=$settlements, isSynced=$isSynced, invalidRecordPaths=$invalidRecordPaths, " +
          "pendingSettlementIds=$pendingSettlementIds, hasPendingWrites=$hasPendingWrites)"
}
