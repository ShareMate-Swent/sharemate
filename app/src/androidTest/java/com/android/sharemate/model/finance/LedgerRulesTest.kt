// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val WAIT_MS = 20_000L
private const val MAX_PURCHASE_CENTS = 100_000_000L
private const val PARTICIPANTS = "participants"
private const val CREATED_AT = "createdAt"
private const val VOIDED_AT = "voidedAt"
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
    await(expense("cap").set(expenseData("cap", amount = MAX_PURCHASE_CENTS)))
    assertEquals(
        1L, await(expense("one-cent").get(Source.SERVER)).getLong(FinanceFields.TOTAL_AMOUNT_CENTS))
    for (amount in listOf(0L, -1L, MAX_PURCHASE_CENTS + 1)) {
      assertDenied(expense("bad-$amount").set(expenseData("bad-$amount", amount = amount)))
    }
    assertDenied(expense("client-time").set(expenseData("client-time") + (CREATED_AT to OLD_TIME)))
    assertDenied(expense("missing-time").set(expenseData("missing-time") - CREATED_AT))
  }

  @Test
  fun expenseCreateRequiresAuthenticatedMemberAuthorAndUniqueCurrentParticipants() {
    assertDenied(expense("forged").set(expenseData("forged") + (FinanceFields.PAID_BY to memberId)))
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
  fun expenseEditIsAuthorOnlyAndCannotRewriteCreationOrForbiddenFields() {
    await(expense().set(expenseData()))
    val initial = requireNotNull(await(expense().get(Source.SERVER)).data)
    assertDenied(expense().set(initial))
    await(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    await(expense().update(PARTICIPANTS, listOf(memberId)))
    assertEquals(
        200L, await(expense().get(Source.SERVER)).getLong(FinanceFields.TOTAL_AMOUNT_CENTS))
    assertDenied(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 0L))
    assertDenied(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, MAX_PURCHASE_CENTS + 1))
    assertDenied(expense().update(PARTICIPANTS, listOf(outsiderId)))
    assertDenied(expense().update(FinanceFields.PAID_BY, memberId))
    assertDenied(expense().update(CREATED_AT, FieldValue.serverTimestamp()))
    assertDenied(expense().update("unapproved", true))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(expense().update(FinanceFields.TOTAL_AMOUNT_CENTS, 300L))
    assertDenied(expense().delete())
  }

  @Test
  fun expenseAuthorCanVoidAndRestoreButAnotherMemberCannot() {
    await(expense().set(expenseData()))
    assertDenied(expense().update(VOIDED_AT, OLD_TIME))
    await(expense().update(VOIDED_AT, FieldValue.serverTimestamp()))
    assertNotNull(await(expense().get(Source.SERVER)).getTimestamp(VOIDED_AT))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(expense().update(VOIDED_AT, null))
    FirebaseEmulator.signInAs("ledger-owner")
    await(expense().update(VOIDED_AT, null))
    assertNull(await(expense().get(Source.SERVER)).get(VOIDED_AT))
    assertDenied(expense().delete())
  }

  @Test
  fun settlementCreateChecksPayerRecipientAmountAndServerTime() {
    await(settlement("one-cent").set(settlementData("one-cent", amount = 1)))
    await(settlement("cap").set(settlementData("cap", amount = MAX_PURCHASE_CENTS)))
    for (amount in listOf(0L, -1L, MAX_PURCHASE_CENTS + 1)) {
      assertDenied(settlement("bad-$amount").set(settlementData("bad-$amount", amount = amount)))
    }
    assertDenied(
        settlement("forged").set(settlementData("forged") + (FinanceFields.PAYER_ID to memberId)))
    assertDenied(
        settlement("outsider-recipient")
            .set(settlementData("outsider-recipient", recipient = outsiderId)))
    assertDenied(settlement("same-party").set(settlementData("same-party", recipient = ownerId)))
    assertDenied(
        settlement("client-time").set(settlementData("client-time") + (CREATED_AT to OLD_TIME)))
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
    assertDenied(settlement().update(VOIDED_AT, OLD_TIME))
    await(settlement().update(VOIDED_AT, FieldValue.serverTimestamp()))
    assertNotNull(await(settlement().get(Source.SERVER)).getTimestamp(VOIDED_AT))
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(settlement().update(VOIDED_AT, null))
    assertDenied(settlement().delete())
    FirebaseEmulator.signInAs("ledger-owner")
    await(settlement().update(VOIDED_AT, null))
    assertNull(await(settlement().get(Source.SERVER)).get(VOIDED_AT))
    assertFalse(await(settlement().get(Source.SERVER)).metadata.isFromCache)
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
    assertDenied(settlement("legacy").update(VOIDED_AT, FieldValue.serverTimestamp()))
    FirebaseEmulator.signInAs("ledger-owner")
    assertDenied(settlement("legacy").update(FinanceFields.AMOUNT_CENTS, 200L))
    await(settlement("legacy").update(VOIDED_AT, FieldValue.serverTimestamp()))
    await(settlement("legacy").update(VOIDED_AT, null))
  }

  @Test
  fun legacyExpenseCannotBeVoidedWithoutTrustedAuthor() {
    val project = FirebaseApp.getInstance().options.projectId
    // A manual debt could be submitted by ownerId while paidBy names memberId.
    val body =
        """{"fields":{"id":{"stringValue":"legacy"},"householdId":{"stringValue":"$householdId"},"paidBy":{"stringValue":"$memberId"},"totalAmountCents":{"integerValue":"100"},"shares":{"mapValue":{"fields":{"$ownerId":{"integerValue":"100"}}}}}}"""
    val connection =
        URL(
                "http://${FirebaseEmulator.HOST}:${FirebaseEmulator.FIRESTORE_PORT}" +
                    "/v1/projects/$project/databases/(default)/documents/households/$householdId/expenses/legacy")
            .openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = WAIT_MS.toInt()
      connection.readTimeout = WAIT_MS.toInt()
      connection.requestMethod = "PATCH"
      connection.setRequestProperty("Authorization", "Bearer owner")
      connection.setRequestProperty("Content-Type", "application/json")
      connection.doOutput = true
      connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
      assertEquals(200, connection.responseCode)
    } finally {
      connection.disconnect()
    }
    FirebaseEmulator.signInAs("ledger-member")
    assertDenied(expense("legacy").update(VOIDED_AT, FieldValue.serverTimestamp()))
    FirebaseEmulator.signInAs("ledger-owner")
    assertDenied(expense("legacy").update(FinanceFields.TOTAL_AMOUNT_CENTS, 200L))
    assertDenied(expense("legacy").update(VOIDED_AT, FieldValue.serverTimestamp()))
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
      amount: Long = 100,
      participants: List<String> = listOf(ownerId, memberId)
  ): Map<String, Any> =
      mapOf(
          FinanceFields.ID to id,
          FinanceFields.HOUSEHOLD_ID to householdId,
          FinanceFields.PAID_BY to author,
          FinanceFields.TOTAL_AMOUNT_CENTS to amount,
          PARTICIPANTS to participants,
          CREATED_AT to FieldValue.serverTimestamp())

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
          CREATED_AT to FieldValue.serverTimestamp())

  private fun <T> await(task: Task<T>): T = Tasks.await(task, WAIT_MS, TimeUnit.MILLISECONDS)

  private fun assertDenied(task: Task<*>) {
    val failure = assertThrows(ExecutionException::class.java) { await(task) }
    assertTrue(
        "Expected PERMISSION_DENIED, got ${failure.cause}",
        (failure.cause as? FirebaseFirestoreException)?.code ==
            FirebaseFirestoreException.Code.PERMISSION_DENIED)
  }
}
