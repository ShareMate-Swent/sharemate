// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.utils.FirebaseEmulator
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestoreException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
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
    val owner = FirebaseEmulator.signInAs("finance-owner")
    val home = households.createHousehold("Home", owner)
    seed(home)
    try {
      val committed = read(home.id) { it.isSynced && it.expenses.isNotEmpty() }
      assertEquals(100L, committed.expenses.single().totalAmountCents)
      firestore.disableNetwork().await()
      val cached = read(home.id) { !it.isSynced && it.expenses.isNotEmpty() }
      assertEquals(committed.expenses, cached.expenses)
      assertFalse(cached.isSynced)
    } finally {
      firestore.enableNetwork().await()
    }
  }

  @Test
  fun outsidersCannotReadPopulatedOrEmptyLedgers() = runBlocking {
    val owner = FirebaseEmulator.signInAs("finance-owner")
    val populated = households.createHousehold("Populated", owner)
    val empty = households.createHousehold("Empty", owner)
    seed(populated)
    FirebaseEmulator.signInAs("finance-outsider")
    for (home in listOf(populated, empty)) {
      val failure = runCatching { read(home.id) { it.isSynced } }.exceptionOrNull()
      assertEquals(
          FirebaseFirestoreException.Code.PERMISSION_DENIED,
          (failure as? FirebaseFirestoreException)?.code)
    }
  }

  @Test
  fun leavingRevokesActiveEmptyAndPopulatedLedgers() = runBlocking {
    for (populated in listOf(false, true)) {
      val owner = FirebaseEmulator.signInAs("finance-owner")
      val home = households.createHousehold("Home", owner)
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
  fun malformedExpenseFailsTheLedgerInsteadOfHidingDebt() = runBlocking {
    val owner = FirebaseEmulator.signInAs("finance-owner")
    val home = households.createHousehold("Home", owner)
    seed(home, sharesAmount = 99)
    val failure = runCatching { read(home.id) { it.isSynced } }.exceptionOrNull()
    assertTrue("Expected invalid financial data, got $failure", failure is IllegalArgumentException)
  }

  private suspend fun read(
      householdId: String,
      predicate: (HouseholdFinanceSnapshot) -> Boolean
  ): HouseholdFinanceSnapshot =
      withTimeout(TIMEOUT_MS) { repository.observeHouseholdFinances(householdId).first(predicate) }

  private fun seed(home: Household, sharesAmount: Long = 100) {
    val project = FirebaseApp.getInstance().options.projectId
    val body =
        """{"fields":{"id":{"stringValue":"expense"},"householdId":{"stringValue":"${home.id}"},"paidBy":{"stringValue":"former-member"},"totalAmountCents":{"integerValue":"100"},"shares":{"mapValue":{"fields":{"former-member":{"integerValue":"$sharesAmount"}}}}}}"""
    val connection =
        URL(
                "http://${FirebaseEmulator.HOST}:${FirebaseEmulator.FIRESTORE_PORT}" +
                    "/v1/projects/$project/databases/(default)/documents/households/${home.id}/expenses/expense")
            .openConnection() as HttpURLConnection
    try {
      connection.connectTimeout = TIMEOUT_MS.toInt()
      connection.readTimeout = TIMEOUT_MS.toInt()
      connection.requestMethod = "PATCH"
      connection.setRequestProperty("Authorization", "Bearer owner")
      connection.setRequestProperty("Content-Type", "application/json")
      connection.doOutput = true
      connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
      assertEquals(200, connection.responseCode)
    } finally {
      connection.disconnect()
    }
  }

  private companion object {
    const val TIMEOUT_MS = 10_000L
  }
}
