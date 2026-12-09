// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.SnapshotMetadata
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class LedgerRecordMappingTest {
  private val serverTime = Timestamp(1_700_000_000L, 123_456_789)
  private val instant = Instant.ofEpochSecond(serverTime.seconds, serverTime.nanoseconds.toLong())

  @Test
  fun newExpenseReadsParticipantsServerTimesAndEqualShares() {
    val mapped =
        expenseDocument(
                newExpense() +
                    mapOf(
                        "participants" to listOf("carol", "alice", "bob"),
                        "voidedAt" to serverTime))
            .toLedgerExpense("home")
    assertEquals(listOf("alice", "bob", "carol"), mapped.participants)
    assertEquals(mapOf("alice" to 1L, "bob" to 0L, "carol" to 0L), mapped.shares)
    assertEquals("former", mapped.authorId)
    assertEquals(instant, mapped.createdAt)
    assertEquals(instant, mapped.voidedAt)
  }

  @Test
  fun legacyExpenseKeepsExplicitSharesIncludingFormerMember() {
    val mapped = expenseDocument(legacyExpense()).toLedgerExpense("home")
    assertNull(mapped.participants)
    assertNull(mapped.authorId)
    assertNull(mapped.createdAt)
    assertEquals(mapOf("former" to 0L, "bob" to 1L), mapped.shares)
    assertEquals("former", mapped.paidBy)
    assertEquals(
        instant,
        expenseDocument(legacyExpense() + ("voidedAt" to serverTime))
            .toLedgerExpense("home")
            .voidedAt)
  }

  @Test
  fun newAndLegacySettlementsReadWithoutChangingAmounts() {
    val newer =
        settlementDocument(newSettlement() + ("voidedAt" to serverTime)).toLedgerSettlement("home")
    assertEquals(1L, newer.amountCents)
    assertEquals(instant, newer.createdAt)
    assertEquals(instant, newer.voidedAt)
    val legacy = settlementDocument(legacySettlement()).toLedgerSettlement("home")
    assertNull(legacy.createdAt)
    assertNull(legacy.voidedAt)
    assertEquals(1L, legacy.amountCents)
    assertEquals(
        instant,
        settlementDocument(legacySettlement() + ("voidedAt" to serverTime))
            .toLedgerSettlement("home")
            .voidedAt)
  }

  @Test
  fun debtorAuthoredManualDebtKeepsSubmitterSeparateFromPayer() {
    val mapped =
        expenseDocument(newExpense() + (FinanceFields.AUTHOR_ID to "bob")).toLedgerExpense("home")
    assertEquals("bob", mapped.authorId)
    assertEquals("former", mapped.paidBy)
    assertEquals(mapOf("bob" to 1L), mapped.shares)
  }

  @Test
  fun newSettlementRespectsCapWhileLegacyAmountsKeepTheirPreviousRange() {
    val maximum = FinanceAmounts.MAX_EXPENSE_CENTS
    assertEquals(
        maximum,
        settlementDocument(newSettlement() + ("amountCents" to maximum))
            .toLedgerSettlement("home")
            .amountCents)
    assertThrows(IllegalArgumentException::class.java) {
      settlementDocument(newSettlement() + ("amountCents" to maximum + 1))
          .toLedgerSettlement("home")
    }
    assertEquals(
        Long.MAX_VALUE,
        settlementDocument(legacySettlement() + ("amountCents" to Long.MAX_VALUE))
            .toLedgerSettlement("home")
            .amountCents)
  }

  @Test
  fun malformedNewRecordsAndPathMismatchesAreRejected() {
    for (fields in
        listOf(
            newExpense() + ("participants" to emptyList<String>()),
            newExpense() + ("participants" to listOf("bob", "bob")),
            newExpense() + ("participants" to listOf("bob", 1L)),
            newExpense() + ("totalAmountCents" to 0L),
            newExpense() - FinanceFields.AUTHOR_ID,
            newExpense() + (FinanceFields.AUTHOR_ID to " "),
            newExpense() + (FinanceFields.AUTHOR_ID to 1L),
            newExpense() + (FinanceFields.AUTHOR_ID to "alice"),
            newExpense() + ("createdAt" to "client time"),
            newExpense() + ("householdId" to "another"),
            newExpense() + ("extra" to true))) {
      assertThrows(IllegalArgumentException::class.java) {
        expenseDocument(fields).toLedgerExpense("home")
      }
    }
    for (fields in
        listOf(
            newSettlement() + ("amountCents" to 0L),
            newSettlement() + ("createdAt" to "client time"),
            newSettlement() + ("voidedAt" to "invalid"),
            newSettlement() + ("id" to "another"))) {
      assertThrows(IllegalArgumentException::class.java) {
        settlementDocument(fields).toLedgerSettlement("home")
      }
    }
  }

  @Test
  fun legacyExpenseRejectsUnexpectedFieldsAndMalformedExplicitShares() {
    for (fields in
        listOf(
            legacyExpense() + ("createdAt" to serverTime),
            legacyExpense() + ("participants" to listOf("bob")),
            legacyExpense() + ("shares" to null),
            legacyExpense() + ("shares" to mapOf(1L to 1L)),
            legacyExpense() + ("shares" to mapOf("bob" to 1)),
            legacyExpense() + ("shares" to mapOf("bob" to 0L)))) {
      assertThrows(IllegalArgumentException::class.java) {
        expenseDocument(fields).toLedgerExpense("home")
      }
    }
  }

  @Test
  fun confirmedNullVoidTimestampsRestoreExpensesAndSettlements() {
    val expense = expenseDocument(newExpense() + ("voidedAt" to null)).toLedgerExpense("home")
    val settlement =
        settlementDocument(newSettlement() + ("voidedAt" to null)).toLedgerSettlement("home")
    assertNull(expense.voidedAt)
    assertNull(settlement.voidedAt)
    val balances =
        BalanceCalculator.calculate(
            HouseholdFinanceSnapshot("home", listOf(expense), listOf(settlement)), emptyList())
    assertEquals(mapOf("bob" to 0L, "former" to 0L), balances.netBalancesCents)
  }

  @Test
  fun missingFirestoreDataIsRejectedForBothRecordTypes() {
    val missing = mock(DocumentSnapshot::class.java)
    assertThrows(IllegalArgumentException::class.java) { missing.toLedgerExpense("home") }
    assertThrows(IllegalArgumentException::class.java) { missing.toLedgerSettlement("home") }
  }

  @Test
  fun pendingServerTimestampsKeepNewRecordsAndVoidsVisible() {
    val pendingExpense =
        expenseDocument(
                newExpense() + mapOf("createdAt" to null, "voidedAt" to null),
                pending = true,
                estimates = mapOf("createdAt" to serverTime, "voidedAt" to serverTime))
            .toLedgerExpense("home")
    assertEquals(instant, pendingExpense.createdAt)
    assertEquals(instant, pendingExpense.voidedAt)
    val pendingSettlement =
        settlementDocument(
                newSettlement() + mapOf("createdAt" to null, "voidedAt" to null),
                pending = true,
                estimates = mapOf("createdAt" to serverTime, "voidedAt" to serverTime))
            .toLedgerSettlement("home")
    assertEquals(instant, pendingSettlement.createdAt)
    assertEquals(instant, pendingSettlement.voidedAt)
    val balances =
        BalanceCalculator.calculate(
            HouseholdFinanceSnapshot("home", listOf(pendingExpense), listOf(pendingSettlement)),
            emptyList())
    assertEquals(emptyMap<String, Long>(), balances.netBalancesCents)
  }

  @Test
  fun pendingNullRestoreIsIncludedButConfirmedNullCreationTimeIsInvalid() {
    val restored =
        expenseDocument(newExpense() + ("voidedAt" to null), pending = true).toLedgerExpense("home")
    assertNull(restored.voidedAt)
    val balances =
        BalanceCalculator.calculate(
            HouseholdFinanceSnapshot("home", listOf(restored), emptyList()), emptyList())
    assertEquals(mapOf("bob" to -1L, "former" to 1L), balances.netBalancesCents)
    val pendingCreation =
        expenseDocument(newExpense() + ("createdAt" to null), pending = true)
            .toLedgerExpense("home")
    assertNull(pendingCreation.createdAt)
    assertThrows(IllegalArgumentException::class.java) {
      expenseDocument(newExpense() - "createdAt", pending = true).toLedgerExpense("home")
    }
    assertThrows(IllegalArgumentException::class.java) {
      expenseDocument(newExpense() + ("createdAt" to null)).toLedgerExpense("home")
    }
    assertThrows(IllegalArgumentException::class.java) {
      settlementDocument(newSettlement() + ("createdAt" to null)).toLedgerSettlement("home")
    }
  }

  private fun newExpense(): Map<String, Any?> =
      mapOf(
          "id" to "e",
          "householdId" to "home",
          "paidBy" to "former",
          FinanceFields.AUTHOR_ID to "former",
          "totalAmountCents" to 1L,
          "participants" to listOf("bob"),
          "createdAt" to serverTime)

  private fun legacyExpense(): Map<String, Any?> =
      mapOf(
          "id" to "e",
          "householdId" to "home",
          "paidBy" to "former",
          "totalAmountCents" to 1L,
          "shares" to mapOf("former" to 0L, "bob" to 1L))

  private fun newSettlement(): Map<String, Any?> = legacySettlement() + ("createdAt" to serverTime)

  private fun legacySettlement(): Map<String, Any?> =
      mapOf(
          "id" to "s",
          "householdId" to "home",
          "payerId" to "bob",
          "recipientId" to "former",
          "amountCents" to 1L)

  private fun expenseDocument(
      fields: Map<String, Any?>,
      pending: Boolean = false,
      estimates: Map<String, Timestamp> = emptyMap()
  ): DocumentSnapshot =
      mock(DocumentSnapshot::class.java).also {
        `when`(it.id).thenReturn("e")
        `when`(it.data).thenReturn(fields)
        val metadata = mock(SnapshotMetadata::class.java)
        `when`(metadata.hasPendingWrites()).thenReturn(pending)
        `when`(it.metadata).thenReturn(metadata)
        for ((field, estimate) in estimates) {
          `when`(it.getTimestamp(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
              .thenReturn(estimate)
        }
      }

  private fun settlementDocument(
      fields: Map<String, Any?>,
      pending: Boolean = false,
      estimates: Map<String, Timestamp> = emptyMap()
  ): DocumentSnapshot =
      mock(DocumentSnapshot::class.java).also {
        `when`(it.id).thenReturn("s")
        `when`(it.data).thenReturn(fields)
        val metadata = mock(SnapshotMetadata::class.java)
        `when`(metadata.hasPendingWrites()).thenReturn(pending)
        `when`(it.metadata).thenReturn(metadata)
        for ((field, estimate) in estimates) {
          `when`(it.getTimestamp(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE))
              .thenReturn(estimate)
        }
      }
}
