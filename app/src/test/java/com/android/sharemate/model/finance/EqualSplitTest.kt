// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.finance

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class EqualSplitTest {
  @Test
  fun remainderGoesToFirstUserIdsRegardlessOfInputOrder() {
    assertEquals(
        mapOf("a" to 1L, "b" to 0L, "c" to 0L), EqualSplit.allocate(1, listOf("c", "a", "b")))
    assertEquals(
        mapOf("a" to 334L, "b" to 334L, "c" to 333L),
        EqualSplit.allocate(1001, listOf("b", "c", "a")))
  }

  @Test
  fun oneParticipantReceivesWholeAmountAndInvalidInputIsRejected() {
    assertEquals(mapOf("only" to 1L), EqualSplit.allocate(1, listOf("only")))
    assertEquals(
        mapOf("only" to Long.MAX_VALUE), EqualSplit.allocate(Long.MAX_VALUE, listOf("only")))
    for (participants in listOf(emptyList(), listOf(" "), listOf("a", "a"))) {
      assertThrows(IllegalArgumentException::class.java) { EqualSplit.allocate(1, participants) }
    }
    assertThrows(IllegalArgumentException::class.java) { EqualSplit.allocate(0, listOf("a")) }
    assertThrows(IllegalArgumentException::class.java) { EqualSplit.allocate(-1, listOf("a")) }
  }

  @Test
  fun newExpenseAcceptsCapButRejectsAmountAboveIt() {
    val maximum = FinanceAmounts.MAX_EXPENSE_CENTS
    assertEquals(
        mapOf("bob" to maximum),
        SharedExpense.fromParticipants("cap", "home", "alice", maximum, listOf("bob")).shares)
    assertThrows(IllegalArgumentException::class.java) {
      SharedExpense.fromParticipants("too-large", "home", "alice", maximum + 1, listOf("bob"))
    }
  }

  @Test
  fun debtorAuthoredExpenseCanOnlyNameThatDebtorAsParticipant() {
    val debt =
        SharedExpense.fromParticipants(
            "debt", "home", "alice", 100, listOf("bob"), authorId = "bob")
    assertEquals("bob", debt.authorId)
    assertEquals("alice", debt.paidBy)
    assertEquals(mapOf("bob" to 100L), debt.shares)
    assertTrue(debt != SharedExpense.fromParticipants("debt", "home", "alice", 100, listOf("bob")))
    assertThrows(IllegalArgumentException::class.java) {
      SharedExpense.fromParticipants(
          "forged", "home", "alice", 100, listOf("bob", "carol"), authorId = "bob")
    }
  }

  @Test
  fun calculatorUsesSplitForNewExpenseAndKeepsFormerMembers() {
    val expense = SharedExpense.fromParticipants("e", "home", "former", 1, listOf("c", "a", "b"))
    val result =
        BalanceCalculator.calculate(
            HouseholdFinanceSnapshot("home", listOf(expense), emptyList()), listOf("a", "b", "c"))
    assertEquals(mapOf("a" to -1L, "b" to 0L, "c" to 0L, "former" to 1L), result.netBalancesCents)
    assertEquals(listOf(Debt("a", "former", 1)), result.debts)
    assertTrue(result.invalidRecordPaths.isEmpty())
  }

  @Test
  fun voidedRecordsAreExcludedAndRestorationIncludesThemAgain() {
    val active = SharedExpense.fromParticipants("e", "home", "alice", 3, listOf("bob"))
    val voided =
        SharedExpense.fromParticipants(
            "e", "home", "alice", 3, listOf("bob"), voidedAt = Instant.EPOCH)
    val payment = Settlement("s", "home", "bob", "alice", 1)
    val voidedPayment = payment.copy(voidedAt = Instant.EPOCH)
    fun calculate(expense: SharedExpense, settlement: Settlement) =
        BalanceCalculator.calculate(
            HouseholdFinanceSnapshot("home", listOf(expense), listOf(settlement)), emptyList())

    assertEquals(mapOf("alice" to -1L, "bob" to 1L), calculate(voided, payment).netBalancesCents)
    assertEquals(
        mapOf("alice" to 3L, "bob" to -3L), calculate(active, voidedPayment).netBalancesCents)
    assertTrue(calculate(voided, voidedPayment).debts.isEmpty())
    assertEquals(mapOf("alice" to 2L, "bob" to -2L), calculate(active, payment).netBalancesCents)
  }

  @Test
  fun invalidRecordFlagsSurviveCalculationWithoutHidingValidBalances() {
    val expense = SharedExpense.fromParticipants("valid", "home", "alice", 1, listOf("bob"))
    val snapshot =
        HouseholdFinanceSnapshot(
            "home", listOf(expense), emptyList(), invalidRecordPaths = listOf("expenses/bad"))
    val result = BalanceCalculator.calculate(snapshot, emptyList())
    assertEquals(mapOf("alice" to 1L, "bob" to -1L), result.netBalancesCents)
    assertEquals(listOf("expenses/bad"), result.invalidRecordPaths)
    assertThrows(UnsupportedOperationException::class.java) {
      (result.invalidRecordPaths as MutableList<String>).clear()
    }
  }

  @Test
  fun givesRemainderCentsToTheFirstMembersInUserIdOrder() {
    assertEquals(
        mapOf("a" to 334L, "b" to 333L, "c" to 333L),
        EqualSplit.shares(1000, listOf("c", "a", "b")))
  }

  @Test
  fun handlesOneMemberOneCentDuplicatesAndNoMembers() {
    assertEquals(mapOf("a" to 1000L), EqualSplit.shares(1000, listOf("a")))
    assertEquals(mapOf("a" to 1L, "b" to 0L), EqualSplit.shares(1, listOf("b", "a")))
    assertEquals(mapOf("a" to 50L, "b" to 50L), EqualSplit.shares(100, listOf("a", "b", "a")))
    assertEquals(emptyMap<String, Long>(), EqualSplit.shares(100, emptyList()))
  }
}
