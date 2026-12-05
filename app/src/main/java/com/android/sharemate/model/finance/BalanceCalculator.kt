// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import java.math.BigInteger
import java.util.logging.Logger

/** Calculates ledger balances from legacy shares or the shared participant split. */
object BalanceCalculator {
  /**
   * Positive nets are credit and negative nets are amounts owed, in CHF cents. Includes current
   * members with zero activity and all historical payers/share participants. Duplicate current
   * member IDs have no additional effect. Nets and debtor/creditor matching use lexical ID order,
   * independent of input iteration order. Greedy matching does not guarantee minimum debt edges.
   *
   * [HouseholdFinanceSnapshot] validates that every record matches its household at construction
   * and defensively copies its collections. This calculation relies on that household invariant.
   *
   * @throws IllegalArgumentException for blank current member IDs. Payment authorization and
   *   overpayment checks belong to the trusted repository, not this historical calculation.
   * @throws ArithmeticException when a final net or debt cannot fit in Long cents. Intermediate
   *   totals use BigInteger, so temporary overflow cannot reject otherwise representable results.
   */
  fun calculate(
      snapshot: HouseholdFinanceSnapshot,
      currentMemberIds: Collection<String>,
  ): BalanceSummary {
    require(currentMemberIds.all { it.isNotBlank() }) { "Current member IDs must not be blank" }
    val nets = sortedMapOf<String, BigInteger>()
    val invalid = LinkedHashSet(snapshot.invalidRecordPaths)
    currentMemberIds.forEach { nets[it] = BigInteger.ZERO }
    snapshot.expenses.forEach { expense ->
      if (expense.voidedAt != null) return@forEach
      val shares =
          try {
            expense.participants?.let { EqualSplit.allocate(expense.totalAmountCents, it) }
                ?: expense.shares
          } catch (error: IllegalArgumentException) {
            val path = "expenses/${expense.id}"
            invalid += path
            logger.warning("Skipping invalid ledger record at $path: ${error.message}")
            return@forEach
          }
      nets[expense.paidBy] =
          (nets[expense.paidBy] ?: BigInteger.ZERO) + BigInteger.valueOf(expense.totalAmountCents)
      shares.forEach { (userId, share) ->
        nets[userId] = (nets[userId] ?: BigInteger.ZERO) - BigInteger.valueOf(share)
      }
    }
    snapshot.settlements.forEach { settlement ->
      if (settlement.voidedAt != null) return@forEach
      val amount = BigInteger.valueOf(settlement.amountCents)
      nets[settlement.payerId] = (nets[settlement.payerId] ?: BigInteger.ZERO) + amount
      nets[settlement.recipientId] = (nets[settlement.recipientId] ?: BigInteger.ZERO) - amount
    }
    val netCents = nets.mapValues { (_, amount) -> exactCents(amount) }
    val debtors = nets.filterValues { it.signum() < 0 }.map { it.key to it.value.negate() }
    val creditors = nets.filterValues { it.signum() > 0 }.map { it.key to it.value }
    val debts = mutableListOf<Debt>()
    var debtorIndex = 0
    var creditorIndex = 0
    var owed = debtors.firstOrNull()?.second ?: BigInteger.ZERO
    var credit = creditors.firstOrNull()?.second ?: BigInteger.ZERO
    while (debtorIndex < debtors.size && creditorIndex < creditors.size) {
      val amount = owed.min(credit)
      debts += Debt(debtors[debtorIndex].first, creditors[creditorIndex].first, exactCents(amount))
      owed -= amount
      credit -= amount
      if (owed.signum() == 0) {
        debtorIndex++
        owed = debtors.getOrNull(debtorIndex)?.second ?: BigInteger.ZERO
      }
      if (credit.signum() == 0) {
        creditorIndex++
        credit = creditors.getOrNull(creditorIndex)?.second ?: BigInteger.ZERO
      }
    }
    return BalanceSummary(snapshot.householdId, netCents, debts, invalid.sorted())
  }

  private val logger = Logger.getLogger(BalanceCalculator::class.java.name)

  private fun exactCents(amount: BigInteger): Long {
    if (amount < BigInteger.valueOf(Long.MIN_VALUE) ||
        amount > BigInteger.valueOf(Long.MAX_VALUE)) {
      throw ArithmeticException("Balance amount exceeds Long cents")
    }
    return amount.toLong()
  }
}
