// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.model.household.HouseholdRepositoryFirestore
import com.android.sharemate.model.item.FirebaseItemRepository
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.utils.FirebaseEmulator
import com.google.firebase.functions.FirebaseFunctions
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies real SDK acknowledgement types, exact cents and idempotent retries. */
@RunWith(AndroidJUnit4::class)
class ExpenseSubmissionEmulatorTest {
  @Before fun clearBefore() = FirebaseEmulator.clear()

  @After fun clearAfter() = FirebaseEmulator.clear()

  @Test
  fun legacyReceiptRoundTripAndReplayPreservePayload() = runBlocking {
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
      val repository = FirebaseExpenseSubmissionRepository(functions)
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
      val inventory = emulatorItemRepository(firestore).addItems(receipt) as ItemWrite.Queued
      inventory.confirmation.await().getOrThrow()
      assertEquals(expense, repository.recordExpense(expense, owner))
      assertEquals(expense, repository.recordExpense(expense, owner))
      val ledger =
          firestore
              .document("households/${expense.householdId}/expenses/${expense.id}")
              .get()
              .await()
      assertEquals(expense.paidBy, ledger.getString("paidBy"))
      assertEquals(expense.shares, ledger.get("shares"))
    }
  }
}
