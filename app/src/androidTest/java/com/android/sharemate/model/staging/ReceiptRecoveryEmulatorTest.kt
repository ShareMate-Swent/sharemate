// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.staging

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.sharemate.model.finance.ExpenseRejectedException
import com.android.sharemate.model.finance.FirebaseExpenseSubmissionRepository
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.item.*
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.emulatorItemRepository
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReceiptRecoveryEmulatorTest {
  @Test
  fun restartBeforeSdkHandoffRecoversOnceAndServerTombstoneBlocksReplay() = runBlocking {
    withTimeout(TIMEOUT) {
      val context = InstrumentationRegistry.getInstrumentation().targetContext
      val db = FirebaseEmulator.firestore
      val owner = FirebaseEmulator.signInAs("receipt-recovery-${UUID.randomUUID()}")
      val home = HouseholdRepositoryFirestore(db).createHousehold("Recovery", owner)
      val id = UUID.randomUUID().toString()
      val receipt =
          InventorySubmission(
              id,
              owner,
              home.id,
              listOf(StagedItem("milk", "Milk", 1, 100)),
              expense = SharedExpense(id, home.id, owner, 100, mapOf(owner to 100L)))
      AndroidInventorySubmissionStore(context, scheduleSync = false).save(receipt)
      // No addItems call: simulate the process stopping before the SDK accepted a batch.
      val restarted = AndroidInventorySubmissionStore(context, scheduleSync = false)
      val items = emulatorItemRepository(db)
      val expenses =
          FirebaseExpenseSubmissionRepository.forReceipts(
              db, FirebaseEmulator.auth, receiptFunctions())
      val sync = ReceiptSynchronization(restarted, items, expenses) {}
      assertTrue(sync.synchronize(owner, home.id, id, owner, false))
      assertTrue(sync.synchronize(owner, home.id, id, owner, false))
      assertEquals(
          ExpenseProgress.CONFIRMED, restarted.loadById(owner, home.id, id)?.expenseProgress)
      assertEquals(
          1,
          db.collection("items")
              .whereEqualTo("householdId", home.id)
              .whereEqualTo("ownerId", owner)
              .get()
              .await()
              .size())
      assertEquals(
          1,
          db.collection("households").document(home.id).collection("expenses").get().await().size())
      val ledger = db.document("households/${home.id}/expenses/$id")
      val createdAt = ledger.get(Source.SERVER).await().getTimestamp("createdAt")
      assertNotNull(createdAt)
      val marker = db.document("users/$owner/expenseSubmissions/$id")
      assertEquals(home.id, marker.get(Source.SERVER).await().getString("householdId"))
      // Simulate losing the local acknowledgement after Firestore committed the batch.
      restarted.save(receipt.withProgress(true, ExpenseProgress.UNKNOWN))
      assertTrue(sync.synchronize(owner, home.id, id, owner, false))
      assertEquals(createdAt, ledger.get(Source.SERVER).await().getTimestamp("createdAt"))
      expenses.deleteReceipt(home.id, id)
      // Even a stale process without the local marker cannot recreate a deleted purchase.
      val replay = items.addItems(receipt) as ItemWrite.Queued
      assertTrue(replay.confirmation.await().isFailure)
      restarted.applyCloudDeletions(owner, home.id, setOf(id))
      assertTrue(sync.synchronize(owner, home.id, id, owner, false))
      assertFalse(db.collection("items").document(receipt.itemId(0)).get().await().exists())
    }
  }

  @Test
  fun recoversAnExistingLegacyMarkerWithoutRewritingTheExpense() = runBlocking {
    withTimeout(TIMEOUT) {
      val db = FirebaseEmulator.firestore
      val owner = FirebaseEmulator.signInAs("receipt-legacy-${UUID.randomUUID()}")
      val home = HouseholdRepositoryFirestore(db).createHousehold("Legacy", owner)
      val expense =
          SharedExpense(UUID.randomUUID().toString(), home.id, owner, 100, mapOf(owner to 100L))
      val functions = receiptFunctions()
      // Simulate an older client that already submitted this charge before upgrading.
      functions
          .getHttpsCallable("recordExpense")
          .call(
              mapOf(
                  "id" to expense.id,
                  "householdId" to expense.householdId,
                  "paidBy" to expense.paidBy,
                  "totalAmountCents" to expense.totalAmountCents.toString(),
                  "shares" to expense.shares.mapValues { it.value.toString() }))
          .await()
      val repository =
          FirebaseExpenseSubmissionRepository.forReceipts(db, FirebaseEmulator.auth, functions)
      assertEquals(expense, repository.recordExpense(expense, owner))
      val ledger =
          db.document("households/${home.id}/expenses/${expense.id}").get(Source.SERVER).await()
      assertEquals(mapOf(owner to 100L), ledger.get("shares"))
      assertNull(ledger.getTimestamp("createdAt"))
    }
  }

  @Test
  fun missingInventoryMarkerRejectsTheWholeDirectBatch() = runBlocking {
    withTimeout(TIMEOUT) {
      val db = FirebaseEmulator.firestore
      val owner = FirebaseEmulator.signInAs("receipt-denied-${UUID.randomUUID()}")
      val home = HouseholdRepositoryFirestore(db).createHousehold("Denied", owner)
      val id = UUID.randomUUID().toString()
      val expense = SharedExpense(id, home.id, owner, 100, mapOf(owner to 100L))
      val repository =
          FirebaseExpenseSubmissionRepository.forReceipts(
              db, FirebaseEmulator.auth, receiptFunctions())
      try {
        repository.recordExpense(expense, owner)
        fail("Receipt expense was accepted without committed inventory")
      } catch (_: ExpenseRejectedException) {
        assertFalse(
            db.document("households/${home.id}/expenses/$id").get(Source.SERVER).await().exists())
        assertFalse(
            db.document("users/$owner/expenseSubmissions/$id").get(Source.SERVER).await().exists())
      }
    }
  }

  private fun receiptFunctions() =
      FirebaseFunctions.getInstance("europe-west6").apply {
        useEmulator(FirebaseEmulator.HOST, FirebaseEmulator.FUNCTIONS_PORT)
      }

  private companion object {
    const val TIMEOUT = 30_000L
  }
}
