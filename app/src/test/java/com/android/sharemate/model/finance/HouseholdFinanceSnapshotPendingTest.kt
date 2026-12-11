// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.model.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HouseholdFinanceSnapshotPendingTest {
  private val debt = SharedExpense.fromParticipants("debt", "home", "alice", 1500, listOf("bob"))
  private val receipt =
      SharedExpense.fromParticipants("receipt", "home", "bob", 600, listOf("alice"))
  private val payment = Settlement("payment", "home", "bob", "alice", 500)

  private fun snapshot(
      pending: Set<String>,
      settlementsPending: Set<String> = emptySet(),
      hasPendingWrites: Boolean = pending.isNotEmpty() || settlementsPending.isNotEmpty(),
  ) =
      HouseholdFinanceSnapshot(
          "home",
          listOf(debt, receipt),
          listOf(payment),
          isSynced = !hasPendingWrites,
          pendingSettlementIds = settlementsPending,
          hasPendingWrites = hasPendingWrites,
          pendingExpenseIds = pending)

  @Test
  fun hidesOnlyThePendingExpensesNamedAndKeepsTheOtherRecords() {
    val hidden = snapshot(setOf("debt", "receipt")).withoutPendingExpenses(setOf("debt"))
    assertEquals(listOf(receipt), hidden.expenses)
    assertEquals(listOf(payment), hidden.settlements)
    assertEquals(setOf("receipt"), hidden.pendingExpenseIds)
    assertTrue(hidden.hasPendingWrites)
    assertFalse(hidden.isSynced)
  }

  @Test
  fun theProvisionalFlagGoesWhenNothingElseIsPending() {
    val hidden = snapshot(setOf("debt")).withoutPendingExpenses(setOf("debt"))
    assertEquals(listOf(receipt), hidden.expenses)
    assertTrue(hidden.pendingExpenseIds.isEmpty())
    assertFalse(hidden.hasPendingWrites)
  }

  @Test
  fun aPendingSettlementKeepsTheProvisionalFlag() {
    val hidden =
        snapshot(setOf("debt"), settlementsPending = setOf("payment"))
            .withoutPendingExpenses(setOf("debt"))
    assertEquals(setOf("payment"), hidden.pendingSettlementIds)
    assertTrue(hidden.hasPendingWrites)
  }

  @Test
  fun aConfirmedOrUnknownIdChangesNothing() {
    val pending = snapshot(setOf("receipt"))
    // "debt" is confirmed (not pending) and "ghost" is not in the ledger.
    assertSame(pending, pending.withoutPendingExpenses(setOf("debt", "ghost")))
    assertSame(pending, pending.withoutPendingExpenses(emptySet()))
  }
}
