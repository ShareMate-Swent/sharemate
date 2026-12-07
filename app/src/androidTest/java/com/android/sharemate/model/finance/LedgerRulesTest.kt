// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 20_000L
private const val EXPENSE_ID = "expense"
private const val SETTLEMENT_ID = "settlement"
private val OLD_TIME = Timestamp(1_000L, 0)

/** Exercises the finance ledger's authenticated create, edit, and void rules. */
@RunWith(AndroidJUnit4::class)
class LedgerRulesTest {
  private val firestore = FirebaseEmulator.firestore
  private lateinit var householdId: String
  private lateinit var ownerId: String
  private lateinit var memberId: String
  private lateinit var outsiderId: String

  @Before
  fun setUp() {
    await(firestore.enableNetwork())
    FirebaseEmulator.clear()
    outsiderId = FirebaseEmulator.signInAs("ledger-outsider")
    memberId = FirebaseEmulator.signInAs("ledger-member")
    ownerId = FirebaseEmulator.signInAs("ledger-owner")
    val households = HouseholdRepositoryFirestore(firestore)
    val home = runBlocking { households.createHousehold("Ledger", ownerId) }
    householdId = home.id
    FirebaseEmulator.signInAs("ledger-member")
    runBlocking { households.joinHousehold(home.inviteCode, memberId) }
    FirebaseEmulator.signInAs("ledger-owner")
  }

  @After
  fun tearDown() {
    await(firestore.enableNetwork())
    await(firestore.waitForPendingWrites())
    FirebaseEmulator.clear()
  }

  @Test
  fun expenseCreateAcceptsOneCentAndCapButRejectsBadAmountsAndClientTime() {
    await(expense("one-cent").set(expenseData("one-cent", amount = 1)))
    await(expense("cap").set(expenseData("cap", amount = FinanceAmounts.MAX_EXPENSE_CENTS)))
    assertEquals(
        1L, await(expense("one-cent").get(Source.SERVER)).getLong(FinanceFields.TOTAL_AMOUNT_CENTS))
    for (amount in listOf(0L, -1L, FinanceAmounts.MAX_EXPENSE_CENTS + 1)) {
      assertDenied(expense("bad-$amount").set(expenseData("bad-$amount", amount = amount)))
    }
    assertDenied(
        expense("client-time")
            .set(expenseData("client-time") + (FinanceFields.CREATED_AT to OLD_TIME)))
    assertDenied(
        expense("missing-time").set(expenseData("missing-time") - FinanceFields.CREATED_AT))
    assertDenied(expense("wrong-id").set(expenseData("other-id")))
    assertDenied(
        expense("wrong-home")
            .set(expenseData("wrong-home") + (FinanceFields.HOUSEHOLD_ID to "other")))
    assertDenied(expense("extra").set(expenseData("extra") + ("unexpected" to true)))
    assertDenied(
        expense("pre-voided")
            .set(expenseData("pre-voided") + (FinanceFields.VOIDED_AT to OLD_TIME)))
  }

  @Test
  fun deletedReceiptCannotBeRecreatedAsAnExpense() {
    FirebaseEmulator.seedDocument(
        "users/$ownerId/receiptDeletions", "deleted", mapOf("deletedAt" to 1L))
    assertDenied(expense("deleted").set(expenseData("deleted")))
    await(expense("not-deleted").set(expenseData("not-deleted")))
  }

  @Test
  fun expenseCreateRequiresAuthenticatedMemberAuthorAndUniqueCurrentParticipants() {
    assertDenied(expense("forged").set(expenseData("forged") + (FinanceFields.PAID_BY to memberId)))
    assertDenied(
        expense("forged-author")
            .set(expenseData("forged-author") + (FinanceFields.AUTHOR_ID to memberId)))
    assertDenied(
        expense("missing-author").set(expenseData("missing-author") - FinanceFields.AUTHOR_ID))
    assertDenied(
        expense("blank-author").set(expenseData("blank-author") + (FinanceFields.AUTHOR_ID to "")))
    assertDenied(
        expense("outsider-party")
            .set(expenseData("outsider-party", participants = listOf(outsiderId))))
    assertDenied(expense("empty-party").set(expenseData("empty-party", participants = emptyList())))
    assertDenied(
        expense("duplicate-party")
            .set(expenseData("duplicate-party", participants = listOf(ownerId, ownerId))))
    FirebaseEmulator.signInAs("ledger-outsider")
    assertDenied(expense("outsider-write").set(expenseData("outsider-write", author = outsiderId)))
  }

  @Test
  fun directExpenseRequiresSignedInAuthorAndPayer() {
    await(expense("purchase").set(expenseData("purchase")))
    await(expense("owes-me").set(expenseData("owes-me", participants = listOf(memberId))))
    assertEquals(
        ownerId, await(expense("owes-me").get(Source.SERVER)).getString(FinanceFields.AUTHOR_ID))
    assertEquals(
        ownerId, await(expense("owes-me").get(Source.SERVER)).getString(FinanceFields.PAID_BY))
    assertDenied(
        expense("i-owe")
            .set(expenseData("i-owe", payer = memberId, participants = listOf(ownerId))))
    assertDenied(
        expense("outsider-creditor")
            .set(
                expenseData(
                    "outsider-creditor", payer = outsiderId, participants = listOf(ownerId))))
    await(expense("owes-me").update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    await(expense("owes-me").update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(expense("owes-me").update(FinanceFields.VOIDED_AT, null))
  }

  @Test
  fun functionOwnedManualDebtIdsCannotBeWrittenByClients() {
    assertDenied(expense("manual-debt-new").set(expenseData("manual-debt-new")))
    seedNewExpense("manual-debt-existing")
    assertTrue(await(expense("manual-debt-existing").get(Source.SERVER)).exists())
    assertDenied(expense("manual-debt-existing").update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    assertDenied(
        expense("manual-debt-existing")
            .update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
    assertDenied(expense("manual-debt-existing").delete())

    seedLegacyExpense("manual-debt-legacy", memberId)
    FirebaseEmulator.signInAs("ledger-member")
    assertTrue(await(expense("manual-debt-existing").get(Source.SERVER)).exists())
    assertTrue(await(expense("manual-debt-legacy").get(Source.SERVER)).exists())
  }

  @Test
  fun functionAuthoredDebtWithDifferentPayerCannotBeChangedByClient() {
    seedNewExpense("function-debt", payer = memberId, participants = listOf(ownerId))
    assertTrue(await(expense("function-debt").get(Source.SERVER)).exists())
    assertDenied(expense("function-debt").update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    assertDenied(
        expense("function-debt").update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(expense("function-debt").update(FinanceFields.TOTAL_AMOUNT_CENTS, 300L))
  }

  @Test
  fun privateHouseholdOwnerCannotWriteFinanceDocuments() {
    val privateHome = runBlocking {
      HouseholdRepositoryFirestore(firestore)
          .createHousehold("Private", ownerId, FridgeType.PRIVATE)
    }
    householdId = privateHome.id
    assertDenied(expense().set(expenseData()))
    assertDenied(settlement().set(settlementData()))
  }

  @Test
  fun membersCanReadLegacyLedgerButOutsidersAndSignedOutUsersCannot() {
    seedLegacyExpense("legacy")
    await(settlement().set(settlementData()))
    FirebaseEmulator.signInAs("ledger-member")
    assertTrue(await(expense("legacy").get(Source.SERVER)).exists())
    assertTrue(await(settlement().get(Source.SERVER)).exists())
    FirebaseEmulator.signInAs("ledger-outsider")
    assertDenied(expense("legacy").get(Source.SERVER))
    assertDenied(settlement().get(Source.SERVER))
    FirebaseEmulator.auth.signOut()
    assertDenied(expense("legacy").get(Source.SERVER))
    assertDenied(settlement().get(Source.SERVER))
  }

  @Test
  fun expenseEditIsAuthorOnlyAndCannotRewriteCreationOrForbiddenFields() {
    await(expense().set(expenseData()))
    val initial = requireNotNull(await(expense().get(Source.SERVER)).data)
    assertDenied(expense().set(initial))
    await(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    await(expense().update(FinanceFields.PARTICIPANTS, listOf(memberId)))
    assertEquals(
        200L, await(expense().get(Source.SERVER)).getLong(FinanceFields.TOTAL_AMOUNT_CENTS))
    assertDenied(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 0L))
    assertDenied(
        expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, FinanceAmounts.MAX_EXPENSE_CENTS + 1))
    await(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 1L))
    await(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, FinanceAmounts.MAX_EXPENSE_CENTS))
    assertDenied(expense().update(FinanceFields.PARTICIPANTS, emptyList<String>()))
    assertDenied(expense().update(FinanceFields.PARTICIPANTS, listOf(ownerId, ownerId)))
    assertDenied(expense().update(FinanceFields.PARTICIPANTS, listOf(outsiderId)))
    assertDenied(
        expense()
            .update(
                mapOf(
                    FinanceFields.TOTAL_AMOUNT_CENTS to 2L,
                    FinanceFields.VOIDED_AT to FieldValue.serverTimestamp())))
    assertDenied(expense().update(FinanceFields.PAID_BY, memberId))
    assertDenied(expense().update(FinanceFields.AUTHOR_ID, memberId))
    assertDenied(expense().update(FinanceFields.CREATED_AT, FieldValue.serverTimestamp()))
    assertDenied(expense().update("unapproved", true))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 300L))
    assertDenied(expense().delete())
  }

  @Test
  fun amountEditKeepsHistoricalParticipantButCannotAddOne() {
    await(expense().set(expenseData()))
    FirebaseEmulator.signInAs("ledger-member")
    runBlocking { HouseholdRepositoryFirestore(firestore).leaveHousehold(memberId) }
    FirebaseEmulator.signInAs("ledger-owner")
    await(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    assertDenied(expense().update(FinanceFields.PARTICIPANTS, listOf(ownerId, memberId)))
  }

  @Test
  fun expenseAuthorCanVoidAndRestoreButAnotherMemberCannot() {
    await(expense().set(expenseData()))
    assertDenied(expense().update(FinanceFields.VOIDED_AT, OLD_TIME))
    await(expense().update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
    assertNotNull(await(expense().get(Source.SERVER)).getTimestamp(FinanceFields.VOIDED_AT))
    assertDenied(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(expense().update(FinanceFields.VOIDED_AT, null))
    FirebaseEmulator.signInAs("ledger-owner")
    await(expense().update(FinanceFields.VOIDED_AT, null))
    assertNull(await(expense().get(Source.SERVER)).get(FinanceFields.VOIDED_AT))
    assertDenied(expense().delete())
  }

  @Test
  fun settlementCreateChecksPayerRecipientAmountAndServerTime() {
    await(settlement("one-cent").set(settlementData("one-cent", amount = 1)))
    await(settlement("cap").set(settlementData("cap", amount = FinanceAmounts.MAX_EXPENSE_CENTS)))
    for (amount in listOf(0L, -1L, FinanceAmounts.MAX_EXPENSE_CENTS + 1)) {
      assertDenied(settlement("bad-$amount").set(settlementData("bad-$amount", amount = amount)))
    }
    assertDenied(
        settlement("forged").set(settlementData("forged") + (FinanceFields.PAYER_ID to memberId)))
    assertDenied(
        settlement("outsider-recipient")
            .set(settlementData("outsider-recipient", recipient = outsiderId)))
    assertDenied(settlement("same-party").set(settlementData("same-party", recipient = ownerId)))
    assertDenied(
        settlement("client-time")
            .set(settlementData("client-time") + (FinanceFields.CREATED_AT to OLD_TIME)))
    assertDenied(
        settlement("missing-time").set(settlementData("missing-time") - FinanceFields.CREATED_AT))
    FirebaseEmulator.signInAs("ledger-outsider")
    assertDenied(
        settlement("outsider-write").set(settlementData("outsider-write", payer = outsiderId)))
  }

  @Test
  fun settlementPayerCanOnlyVoidAndRestore() {
    await(settlement().set(settlementData()))
    val initial = requireNotNull(await(settlement().get(Source.SERVER)).data)
    assertDenied(settlement().set(initial))
    assertDenied(settlement().update(FinanceFields.AMOUNT_CENTS, 200L))
    assertDenied(settlement().update(FinanceFields.RECIPIENT_ID, outsiderId))
    assertDenied(settlement().update(FinanceFields.VOIDED_AT, OLD_TIME))
    await(settlement().update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
    assertNotNull(await(settlement().get(Source.SERVER)).getTimestamp(FinanceFields.VOIDED_AT))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(settlement().update(FinanceFields.VOIDED_AT, null))
    assertDenied(settlement().delete())
    FirebaseEmulator.signInAs("ledger-owner")
    await(settlement().update(FinanceFields.VOIDED_AT, null))
    assertNull(await(settlement().get(Source.SERVER)).get(FinanceFields.VOIDED_AT))
  }

  @Test
  fun legacySettlementCanOnlyBeVoidedByItsPayer() {
    FirebaseEmulator.seedDocument(
        "households/$householdId/${FirestoreCollections.SETTLEMENTS}",
        "legacy",
        mapOf(
            FinanceFields.ID to "legacy",
            FinanceFields.HOUSEHOLD_ID to householdId,
            FinanceFields.PAYER_ID to ownerId,
            FinanceFields.RECIPIENT_ID to memberId,
            FinanceFields.AMOUNT_CENTS to 100L))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(settlement("legacy").update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
    FirebaseEmulator.signInAs("ledger-owner")
    assertDenied(settlement("legacy").update(FinanceFields.AMOUNT_CENTS, 200L))
    await(settlement("legacy").update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
    await(settlement("legacy").update(FinanceFields.VOIDED_AT, null))
  }

  @Test
  fun legacyExpenseCannotBeVoidedWithoutTrustedAuthor() {
    // A manual debt could be submitted by ownerId while paidBy names memberId.
    seedLegacyExpense("legacy", memberId)
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(expense("legacy").update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
    FirebaseEmulator.signInAs("ledger-owner")
    assertDenied(expense("legacy").update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    assertDenied(expense("legacy").update(FinanceFields.VOIDED_AT, FieldValue.serverTimestamp()))
  }

  private fun seedLegacyExpense(id: String, paidBy: String = ownerId) {
    FirebaseEmulator.seedDocument(
        "households/$householdId/${FirestoreCollections.EXPENSES}",
        id,
        mapOf(
            FinanceFields.ID to id,
            FinanceFields.HOUSEHOLD_ID to householdId,
            FinanceFields.PAID_BY to paidBy,
            FinanceFields.TOTAL_AMOUNT_CENTS to 100L,
            FinanceFields.SHARES to mapOf(ownerId to 100L)))
  }

  private fun seedNewExpense(
      id: String,
      payer: String = ownerId,
      participants: List<String> = listOf(memberId)
  ) {
    FirebaseEmulator.seedDocument(
        "households/$householdId/${FirestoreCollections.EXPENSES}",
        id,
        mapOf(
            FinanceFields.ID to id,
            FinanceFields.HOUSEHOLD_ID to householdId,
            FinanceFields.AUTHOR_ID to ownerId,
            FinanceFields.PAID_BY to payer,
            FinanceFields.TOTAL_AMOUNT_CENTS to 100L,
            FinanceFields.PARTICIPANTS to participants,
            FinanceFields.CREATED_AT to OLD_TIME))
  }

  private fun expense(id: String = EXPENSE_ID): DocumentReference =
      firestore
          .collection(FirestoreCollections.HOUSEHOLDS)
          .document(householdId)
          .collection(FirestoreCollections.EXPENSES)
          .document(id)

  private fun settlement(id: String = SETTLEMENT_ID): DocumentReference =
      firestore
          .collection(FirestoreCollections.HOUSEHOLDS)
          .document(householdId)
          .collection(FirestoreCollections.SETTLEMENTS)
          .document(id)

  private fun expenseData(
      id: String = EXPENSE_ID,
      author: String = ownerId,
      payer: String = author,
      amount: Long = 100,
      participants: List<String> = listOf(ownerId, memberId)
  ): Map<String, Any> =
      mapOf(
          FinanceFields.ID to id,
          FinanceFields.HOUSEHOLD_ID to householdId,
          FinanceFields.PAID_BY to payer,
          FinanceFields.AUTHOR_ID to author,
          FinanceFields.TOTAL_AMOUNT_CENTS to amount,
          FinanceFields.PARTICIPANTS to participants,
          FinanceFields.CREATED_AT to FieldValue.serverTimestamp())

  private fun settlementData(
      id: String = SETTLEMENT_ID,
      payer: String = ownerId,
      recipient: String = memberId,
      amount: Long = 100
  ): Map<String, Any> =
      mapOf(
          FinanceFields.ID to id,
          FinanceFields.HOUSEHOLD_ID to householdId,
          FinanceFields.PAYER_ID to payer,
          FinanceFields.RECIPIENT_ID to recipient,
          FinanceFields.AMOUNT_CENTS to amount,
          FinanceFields.CREATED_AT to FieldValue.serverTimestamp())

  private fun <T> await(task: Task<T>): T = Tasks.await(task, WAIT_MS, TimeUnit.MILLISECONDS)

  private fun assertDenied(task: Task<*>) {
    val failure = assertThrows(ExecutionException::class.java) { await(task) }
    assertTrue(
        "Expected PERMISSION_DENIED, got ${failure.cause}",
        (failure.cause as? FirebaseFirestoreException)?.code ==
            FirebaseFirestoreException.Code.PERMISSION_DENIED)
  }
}
