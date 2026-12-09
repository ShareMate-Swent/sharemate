// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.item.ExpenseProgress
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.staging.AndroidInventorySubmissionStore
import com.android.sharemate.model.staging.ReceiptSynchronization
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.utils.FirebaseEmulator
import com.android.sharemate.utils.emulatorItemRepository
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies real SDK acknowledgement types, exact cents and idempotent retries. */
@RunWith(AndroidJUnit4::class)
class ExpenseSubmissionEmulatorTest {
  @Before fun clearBefore() = FirebaseEmulator.clear()

  @After fun clearAfter() = FirebaseEmulator.clear()

  @Test
  fun restartRecoversOneLegacyChargeAndPreservesExistingInventory() = runBlocking {
    withTimeout(60_000) {
      val owner = FirebaseEmulator.signInAs("expense-owner")
      val firestore = FirebaseEmulator.firestore
      val households = HouseholdRepositoryFirestore(firestore)
      val home = households.createHousehold("Legacy purchase", owner)
      val payer = FirebaseEmulator.signInAs("expense-payer")
      households.joinHousehold(home.inviteCode, payer)
      FirebaseEmulator.signInAs("expense-owner")
      val functions = FirebaseFunctions.getInstance(FirebaseExpenseSubmissionRepository.REGION)
      functions.useEmulator(FirebaseEmulator.HOST, FirebaseEmulator.FUNCTIONS_PORT)
      val repository =
          FirebaseExpenseSubmissionRepository.forReceipts(
              firestore, FirebaseEmulator.auth, functions)
      val expense =
          SharedExpense(
              UUID.randomUUID().toString(),
              home.id,
              payer,
              100_000_000L,
              mapOf(owner to 100_000_000L, payer to 0L))
      val receipt =
          InventorySubmission(
              expense.id,
              owner,
              expense.householdId,
              listOf(
                  StagedItem("fixture", "Legacy purchase", priceCents = expense.totalAmountCents)),
              expense = expense)
      val items = emulatorItemRepository(firestore)
      val inventory = items.addItems(receipt) as ItemWrite.Queued
      inventory.confirmation.await().getOrThrow()
      FirebaseEmulator.seedDocument(
          "financeOperations",
          "legacyReceiptRecovery",
          mapOf("inventoryCreatedBeforeMillis" to 4_102_444_800_000L))
      val inventoryPath = "users/$owner/inventorySubmissions/${receipt.id}"
      val originalInventory = FirebaseEmulator.documentFields(inventoryPath)
      assertNotNull(originalInventory)
      val context = InstrumentationRegistry.getInstrumentation().targetContext
      AndroidInventorySubmissionStore(context, scheduleSync = false)
          .save(receipt.withProgress(true, ExpenseProgress.UNKNOWN))
      val restarted = AndroidInventorySubmissionStore(context, scheduleSync = false)
      val sync = ReceiptSynchronization(restarted, items, repository) {}
      repeat(2) { assertTrue(sync.synchronize(owner, home.id, receipt.id, owner, false)) }
      assertEquals(
          ExpenseProgress.CONFIRMED,
          restarted.loadById(owner, home.id, receipt.id)?.expenseProgress)
      assertEquals(
          originalInventory.toString(), FirebaseEmulator.documentFields(inventoryPath).toString())
      val ledger =
          firestore
              .collection("households")
              .document(home.id)
              .collection("expenses")
              .get(Source.SERVER)
              .await()
              .documents
              .single()
      assertEquals(expense.id, ledger.id)
      assertEquals(expense.paidBy, ledger.getString("paidBy"))
      assertEquals(expense.shares, ledger.get("shares"))
    }
  }
}
