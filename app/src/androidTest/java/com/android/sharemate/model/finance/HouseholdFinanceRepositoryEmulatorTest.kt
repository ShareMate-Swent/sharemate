// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.FirestoreCollections
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the active finance ledger's cache and household access against Firestore rules. */
@RunWith(AndroidJUnit4::class)
class HouseholdFinanceRepositoryEmulatorTest {
  private val firestore = FirebaseEmulator.firestore
  private val households = HouseholdRepositoryFirestore(firestore)
  private val repository =
      FirestoreHouseholdFinanceRepository(
          firestore,
          object : SettlementRepository {
            override suspend fun recordSettlement(settlement: Settlement): Settlement =
                error("Unexpected settlement write")
          })

  @Before fun setUp() = FirebaseEmulator.clear()

  @After fun tearDown() = FirebaseEmulator.clear()

  @Test
  fun filledCachePublishesProvisionalBalancesOffline() = runBlocking {
    val owner = FirebaseEmulator.signInAs(OWNER_ID)
    val home = households.createHousehold(HOME_NAME, owner)
    seed(home)
    seedSettlement(home)
    try {
      val committed =
          read(home.id) { it.isSynced && it.expenses.isNotEmpty() && it.settlements.isNotEmpty() }
      assertEquals(EXPENSE_AMOUNT_CENTS, committed.expenses.single().totalAmountCents)
      assertEquals(SETTLEMENT_AMOUNT_CENTS, committed.settlements.single().amountCents)
      firestore.disableNetwork().await()
      val cached =
          read(home.id) { !it.isSynced && it.expenses.isNotEmpty() && it.settlements.isNotEmpty() }
      assertEquals(committed.expenses, cached.expenses)
      assertEquals(committed.settlements, cached.settlements)
      assertFalse(cached.isSynced)
    } finally {
      firestore.enableNetwork().await()
    }
  }

  @Test
  fun outsidersCannotReadPopulatedOrEmptyLedgers() = runBlocking {
    val owner = FirebaseEmulator.signInAs(OWNER_ID)
    val populated = households.createHousehold("Populated", owner)
    val empty = households.createHousehold("Empty", owner)
    seed(populated)
    val outsider = FirebaseEmulator.signInAs(OUTSIDER_ID)
    firestore
        .collection(FirestoreCollections.USERS)
        .document(outsider)
        .set(mapOf(FinanceFields.HOUSEHOLD_ID to populated.id))
        .await()
    for (home in listOf(populated, empty)) {
      assertDeniedRead(home.id)
    }
    FirebaseEmulator.signOut()
    for (home in listOf(populated, empty)) assertDeniedRead(home.id)
  }

  @Test
  fun privateOwnersAndMissingHouseholdsCannotReadLedgers() = runBlocking {
    val owner = FirebaseEmulator.signInAs(OWNER_ID)
    val privateHome = households.createHousehold(PRIVATE_HOME_NAME, owner, FridgeType.PRIVATE)
    seed(privateHome)
    assertDeniedRead(privateHome.id)
    assertDeniedRead(MISSING_HOUSEHOLD_ID)
  }

  @Test
  fun clientsCannotCreateUpdateOrDeleteExpenses() = runBlocking {
    val owner = FirebaseEmulator.signInAs(OWNER_ID)
    val home = households.createHousehold(HOME_NAME, owner)
    seed(home)
    val existing = expenses(home.id).document(EXPENSE_ID)
    val proposed =
        mapOf(
            FinanceFields.ID to NEW_EXPENSE_ID,
            FinanceFields.HOUSEHOLD_ID to home.id,
            FinanceFields.PAID_BY to owner,
            FinanceFields.TOTAL_AMOUNT_CENTS to EXPENSE_AMOUNT_CENTS,
            FinanceFields.SHARES to mapOf(owner to EXPENSE_AMOUNT_CENTS))
    for (write in
        listOf<() -> com.google.android.gms.tasks.Task<Void>>(
            { expenses(home.id).document(NEW_EXPENSE_ID).set(proposed) },
            { existing.update(FinanceFields.TOTAL_AMOUNT_CENTS, EXPENSE_AMOUNT_CENTS + 1) },
            { existing.delete() })) {
      val failure = runCatching { write().await() }.exceptionOrNull()
      assertEquals(
          FirebaseFirestoreException.Code.PERMISSION_DENIED,
          (failure as? FirebaseFirestoreException)?.code)
    }
    assertEquals(
        EXPENSE_AMOUNT_CENTS,
        existing.get(Source.SERVER).await().getLong(FinanceFields.TOTAL_AMOUNT_CENTS))
    assertFalse(expenses(home.id).document(NEW_EXPENSE_ID).get(Source.SERVER).await().exists())
  }

  @Test
  fun leavingRevokesActiveEmptyAndPopulatedLedgers() = runBlocking {
    for (populated in listOf(false, true)) {
      val owner = FirebaseEmulator.signInAs(OWNER_ID)
      val home = households.createHousehold(HOME_NAME, owner)
      if (populated) seed(home)
      val member = FirebaseEmulator.signInAs("finance-member-$populated")
      households.joinHousehold(home.inviteCode, member)
      val initial = CompletableDeferred<Unit>()
      val observation = async {
        runCatching {
              repository.observeHouseholdFinances(home.id).collect {
                if (it.isSynced) initial.complete(Unit)
              }
            }
            .exceptionOrNull()
      }
      try {
        withTimeout(TIMEOUT_MS) { initial.await() }
        households.leaveHousehold(member)
        val failure = withTimeout(TIMEOUT_MS) { observation.await() }
        assertEquals(
            FirebaseFirestoreException.Code.PERMISSION_DENIED,
            (failure as? FirebaseFirestoreException)?.code)
      } finally {
        observation.cancelAndJoin()
      }
    }
  }

  @Test
  fun malformedExpenseFlagsIncompleteLedger() = runBlocking {
    val owner = FirebaseEmulator.signInAs(OWNER_ID)
    val home = households.createHousehold(HOME_NAME, owner)
    seed(home, sharesAmount = MALFORMED_SHARE_CENTS)
    val snapshot = read(home.id) { it.isSynced && it.invalidRecordPaths.isNotEmpty() }
    assertEquals(listOf("expenses/$EXPENSE_ID"), snapshot.invalidRecordPaths)
    assertTrue(snapshot.expenses.isEmpty())
  }

  @Test
  fun malformedSettlementFlagsIncompleteLedger() = runBlocking {
    val owner = FirebaseEmulator.signInAs(OWNER_ID)
    val home = households.createHousehold(HOME_NAME, owner)
    seed(home)
    seedSettlement(home, amountCents = 0)
    val snapshot = read(home.id) { it.isSynced && it.invalidRecordPaths.isNotEmpty() }
    assertEquals(listOf("settlements/$SETTLEMENT_ID"), snapshot.invalidRecordPaths)
    assertEquals(1, snapshot.expenses.size)
    assertTrue(snapshot.settlements.isEmpty())
  }

  private suspend fun assertDeniedRead(householdId: String) {
    val failure = runCatching { read(householdId) { it.isSynced } }.exceptionOrNull()
    assertEquals(
        FirebaseFirestoreException.Code.PERMISSION_DENIED,
        (failure as? FirebaseFirestoreException)?.code)
  }

  private fun expenses(householdId: String) =
      firestore
          .collection(FirestoreCollections.HOUSEHOLDS)
          .document(householdId)
          .collection(FirestoreCollections.EXPENSES)

  private fun seedSettlement(home: Household, amountCents: Long = SETTLEMENT_AMOUNT_CENTS) {
    FirebaseEmulator.seedDocument(
        "${FirestoreCollections.HOUSEHOLDS}/${home.id}/${FirestoreCollections.SETTLEMENTS}",
        SETTLEMENT_ID,
        mapOf(
            FinanceFields.ID to SETTLEMENT_ID,
            FinanceFields.HOUSEHOLD_ID to home.id,
            FinanceFields.PAYER_ID to FORMER_MEMBER_ID,
            FinanceFields.RECIPIENT_ID to OWNER_ID,
            FinanceFields.AMOUNT_CENTS to amountCents))
  }

  private suspend fun read(
      householdId: String,
      predicate: (HouseholdFinanceSnapshot) -> Boolean
  ): HouseholdFinanceSnapshot =
      withTimeout(TIMEOUT_MS) { repository.observeHouseholdFinances(householdId).first(predicate) }

  private fun seed(home: Household, sharesAmount: Long = EXPENSE_AMOUNT_CENTS) {
    val project = FirebaseApp.getInstance().options.projectId
    val body =
        """{"fields":{"id":{"stringValue":"$EXPENSE_ID"},"householdId":{"stringValue":"${home.id}"},"paidBy":{"stringValue":"$FORMER_MEMBER_ID"},"totalAmountCents":{"integerValue":"$EXPENSE_AMOUNT_CENTS"},"shares":{"mapValue":{"fields":{"$FORMER_MEMBER_ID":{"integerValue":"$sharesAmount"}}}}}}"""
    val connection =
        URL(
                "http://${FirebaseEmulator.HOST}:${FirebaseEmulator.FIRESTORE_PORT}" +
                    "/v1/projects/$project/databases/(default)/documents/${FirestoreCollections.HOUSEHOLDS}/${home.id}/${FirestoreCollections.EXPENSES}/$EXPENSE_ID")
            .openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = TIMEOUT_MS.toInt()
      connection.readTimeout = TIMEOUT_MS.toInt()
      connection.requestMethod = "PATCH"
      connection.setRequestProperty("Authorization", ADMIN_BEARER)
      connection.setRequestProperty("Content-Type", "application/json")
      connection.doOutput = true
      connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
      assertEquals(HTTP_OK, connection.responseCode)
    } finally {
      connection.disconnect()
    }
  }

  private companion object {
    const val TIMEOUT_MS = 10_000L
    const val OWNER_ID = "finance-owner"
    const val OUTSIDER_ID = "finance-outsider"
    const val FORMER_MEMBER_ID = "former-member"
    const val HOME_NAME = "Home"
    const val PRIVATE_HOME_NAME = "Private"
    const val MISSING_HOUSEHOLD_ID = "missing"
    const val EXPENSE_ID = "expense"
    const val NEW_EXPENSE_ID = "new"
    const val SETTLEMENT_ID = "settlement"
    const val EXPENSE_AMOUNT_CENTS = 100L
    const val MALFORMED_SHARE_CENTS = 99L
    const val SETTLEMENT_AMOUNT_CENTS = 40L
    const val ADMIN_BEARER = "Bearer owner"
    const val HTTP_OK = 200
  }
}
