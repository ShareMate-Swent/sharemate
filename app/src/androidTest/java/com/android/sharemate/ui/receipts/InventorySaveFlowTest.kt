// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.R
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.item.*
import com.android.sharemate.model.profile.UserProfile
import com.android.sharemate.model.profile.UserProfileRepository
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.utils.FirebaseEmulator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InventorySaveFlowTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @Before
  fun configureFirebaseBeforeOpeningHistory() {
    FirebaseEmulator.auth
    FirebaseEmulator.firestore
  }

  private fun seedHistory(submission: InventorySubmission) {
    kotlinx.coroutines.runBlocking {
      val store =
          com.android.sharemate.model.staging.AndroidInventorySubmissionStore(compose.activity)
      store.save(submission)
      store.saveDetails(
          com.android.sharemate.model.staging.ReceiptDetails(
              submission.id,
              submission.ownerId,
              submission.householdId,
              "",
              System.currentTimeMillis()))
    }
  }

  private fun openHistoryReceipt(id: String) {
    compose.waitUntil(TIMEOUT) {
      compose.onAllNodesWithTag("receipt_card_$id").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag("receipt_card_$id").performClick()
    compose.reviewFromDetailIfShown()
  }

  @Test
  fun memberLoadingKeepsInventoryAvailableAndResolvesDisplayNameEmailAndUid() {
    val profiles = CompletableDeferred<List<UserProfile>>()
    val repository =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = Unit

          override fun observeMembers(householdId: String) =
              kotlinx.coroutines.flow.flow { emit(profiles.await()) }
        }
    val submission =
        InventorySubmission(
            "12345678-1234-1234-1234-123456789abc",
            "owner",
            "home",
            listOf(StagedItem("milk", "Milk", 2, 1000)),
            draft = true)
    seedHistory(submission)
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            ControlledItems(),
            "owner",
            "home",
            true,
            expenseRepository =
                object : ExpenseSubmissionRepository {
                  override suspend fun recordExpense(
                      expense: SharedExpense,
                      submitterId: String
                  ): SharedExpense = error("No submission")
                },
            profileRepository = repository,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    openHistoryReceipt(submission.id)
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose
        .onNodeWithText(compose.activity.getString(R.string.purchase_members_loading))
        .assertIsDisplayed()
    compose.onNodeWithTag("staging_confirm_purchase").assertIsNotEnabled()
    compose.runOnIdle {
      profiles.complete(
          listOf(
              UserProfile("owner", displayName = "Alice"),
              UserProfile("bob", email = "bob@example.org"),
              UserProfile("charlie")))
    }
    compose
        .onNodeWithText(compose.activity.getString(R.string.purchase_members_loading))
        .assertDoesNotExist()
    compose
        .onNodeWithTag(StagingTestTags.PAYER)
        .performScrollTo()
        .assertTextContains(compose.activity.getString(R.string.household_members_you))
    // The current user (Alice) is "You"; the others appear once, in "Share equally with". "Paid by"
    // is a dropdown, so its options only exist while it is open.
    compose.onAllNodesWithText("bob@example.org").assertCountEquals(1)
    compose.onAllNodesWithText("charlie").assertCountEquals(1)
  }

  @Test
  fun listenerFailureAndRetryKeepDraftSelectionsUntilFreshMembershipArrives() {
    val updates =
        kotlinx.coroutines.channels.Channel<List<UserProfile>>(
            kotlinx.coroutines.channels.Channel.UNLIMITED)
    val profiles =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = Unit

          override fun observeMembers(householdId: String) =
              kotlinx.coroutines.flow.flow {
                for (members in updates) {
                  check(members.isNotEmpty()) { "listener failed" }
                  emit(members)
                }
              }
        }
    val submission =
        InventorySubmission(
            "12345678-1234-1234-1234-123456789abc",
            "owner",
            "home",
            listOf(StagedItem("milk", "Milk", 2, 1000)),
            draft = true)
    seedHistory(submission)
    updates.trySend(listOf(UserProfile("owner"), UserProfile("bob")))
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            ControlledItems(),
            "owner",
            "home",
            true,
            expenseRepository =
                object : ExpenseSubmissionRepository {
                  override suspend fun recordExpense(
                      expense: SharedExpense,
                      submitterId: String
                  ): SharedExpense = error("No submission")
                },
            profileRepository = profiles,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    openHistoryReceipt(submission.id)
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose.onNodeWithTag("staging_participant_bob").performScrollTo().performClick()
    compose.onNodeWithTag("staging_confirm_purchase").assertIsEnabled()
    compose.runOnIdle { updates.trySend(emptyList()) }
    compose.onNodeWithTag("staging_confirm_purchase").assertIsNotEnabled()
    compose
        .onNodeWithTag(StagingTestTags.PAYER)
        .performScrollTo()
        .assertTextContains(compose.activity.getString(R.string.household_members_you))
    compose.onNodeWithTag("staging_participant_bob").performScrollTo().assertIsOn()
    // Pinned above "Confirm purchase": shown without scrolling.
    compose.onNodeWithTag("purchase_members_retry").assertIsDisplayed().performClick()
    compose.onNodeWithTag("staging_confirm_purchase").assertIsNotEnabled()
    compose.onNodeWithTag("staging_participant_bob").performScrollTo().assertIsOn()
    compose.runOnIdle { updates.trySend(listOf(UserProfile("owner"), UserProfile("bob"))) }
    compose.onNodeWithTag("staging_confirm_purchase").assertIsEnabled()
    compose.onNodeWithTag("staging_participant_bob").performScrollTo().assertIsOn()
    updates.close()
  }

  @Test
  fun memberListenerFailureOffersWorkingRetry() {
    var attempts = 0
    val profiles =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = Unit

          override fun observeMembers(householdId: String) =
              kotlinx.coroutines.flow.flow<List<UserProfile>> {
                if (attempts++ == 0) error("offline")
                emit(listOf(UserProfile("owner", displayName = "Alice")))
              }
        }
    val expenses =
        object : ExpenseSubmissionRepository {
          override suspend fun recordExpense(expense: SharedExpense, submitterId: String) =
              error("No submission expected")
        }
    val submission =
        InventorySubmission(
            java.util.UUID.randomUUID().toString(),
            "member-retry-owner",
            "member-retry-home",
            listOf(StagedItem("milk", "Milk", 1, 100)),
            draft = true)
    seedHistory(submission)
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            ControlledItems(),
            "member-retry-owner",
            "member-retry-home",
            true,
            expenseRepository = expenses,
            profileRepository = profiles,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    openHistoryReceipt(submission.id)
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose.waitUntil(TIMEOUT) {
      compose.onAllNodesWithTag("purchase_members_retry").fetchSemanticsNodes().isNotEmpty()
    }
    // Pinned above "Confirm purchase": shown without scrolling.
    compose.onNodeWithTag("purchase_members_retry").assertIsDisplayed().performClick()
    compose.onNodeWithTag("purchase_members_retry").assertDoesNotExist()
    compose.runOnIdle { assertEquals(2, attempts) }
  }

  @Test
  fun unavailableProfilesAndPrivateHouseholdsKeepInventoryEntryAvailable() {
    val shared = mutableStateOf(false)
    val profilesAvailable = mutableStateOf(false)
    val profiles =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = Unit

          override fun observeMembers(householdId: String) =
              flowOf(listOf(UserProfile("owner", displayName = "Alice")))
        }
    val expenses =
        object : ExpenseSubmissionRepository {
          override suspend fun recordExpense(
              expense: SharedExpense,
              submitterId: String
          ): SharedExpense = error("No purchase expected")
        }
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            ControlledItems(),
            "services-owner",
            "services-home",
            shared.value,
            expenseRepository = expenses,
            profileRepository = profiles.takeIf { profilesAvailable.value },
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    val app = compose.activity
    compose.onNodeWithText(app.getString(R.string.scan_receipt)).assertIsEnabled()
    compose.onNodeWithText(app.getString(R.string.receipt_scan_purchase)).assertDoesNotExist()
    compose.onNodeWithTag("purchase_members_retry").assertDoesNotExist()
    compose.runOnIdle { shared.value = true }
    compose.onNodeWithText(app.getString(R.string.scan_receipt)).assertIsEnabled()
    compose
        .onNodeWithContentDescription(app.getString(R.string.receipt_more_actions))
        .assertDoesNotExist()
    compose.onNodeWithText(app.getString(R.string.purchase_members_loading)).assertDoesNotExist()
    compose.runOnIdle { profilesAvailable.value = true }
    compose.onNodeWithText(app.getString(R.string.scan_receipt)).assertIsEnabled()
    compose.runOnIdle { shared.value = false }
    compose.onNodeWithText(app.getString(R.string.scan_receipt)).assertIsEnabled()
    compose.onNodeWithText(app.getString(R.string.receipt_scan_purchase)).assertDoesNotExist()
    compose.onNodeWithTag("purchase_members_retry").assertDoesNotExist()
  }

  /**
   * Reopening a saved purchase whose participant left the household drops them from the split and
   * asks for a new review of the sharing before the purchase can be saved again.
   */
  @Test
  fun savedPurchaseAsksForReviewWhenAParticipantLeftTheHousehold() {
    val id = java.util.UUID.randomUUID().toString()
    val owner = "uid-owner"
    val home = "uid-home"
    val profiles =
        object : UserProfileRepository {
          override suspend fun savePublicProfile(profile: UserProfile) = Unit

          override fun observeMembers(householdId: String) =
              flowOf(listOf(UserProfile(owner, displayName = "Alice")))
        }
    seedHistory(
        InventorySubmission(
            id,
            owner,
            home,
            listOf(StagedItem("milk", "Milk", 2, 1000)),
            expense = SharedExpense(id, home, owner, 1000, mapOf("bob" to 1000L)),
            inventoryConfirmed = true,
            expenseProgress = ExpenseProgress.CONFIRMED))
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            ControlledItems(),
            owner,
            home,
            true,
            expenseRepository =
                object : ExpenseSubmissionRepository {
                  override suspend fun recordExpense(expense: SharedExpense, submitterId: String) =
                      error("No submission expected")
                },
            profileRepository = profiles,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    openHistoryReceipt(id)
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose
        .onNodeWithTag(StagingTestTags.PURCHASE_ERROR)
        .performScrollTo()
        .assertTextContains(compose.activity.getString(R.string.purchase_membership_changed))
    compose.onNodeWithTag("staging_participant_bob").assertDoesNotExist()
    compose.onNodeWithTag("staging_participant_$owner").performScrollTo().assertIsOff()
    compose.onNodeWithTag("staging_confirm_purchase").assertIsNotEnabled()
  }

  private class ControlledItems(
      val status: MutableStateFlow<InventorySubmissionStatus> =
          MutableStateFlow(InventorySubmissionStatus.PENDING),
      val ack: CompletableDeferred<Result<Unit>> = CompletableDeferred(),
  ) : ItemRepository {
    override suspend fun readItemFromServer(itemId: String): ItemServerRead = error("Not used")

    val calls = mutableListOf<InventorySubmission>()

    override fun addItems(submission: InventorySubmission): ItemWrite {
      calls += submission
      status.value = InventorySubmissionStatus.PENDING
      return ItemWrite.Queued(ack)
    }

    override fun observeSubmission(submission: InventorySubmission) = status

    override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> =
        error("Server inventory reads are not used in this test")

    override fun getFridgeItems(householdId: String, userId: String) = flowOf(emptyList<Item>())

    override fun addItem(item: Item): ItemAdd = error("Unexpected single-item save")

    override suspend fun updateItemImageIfAbsent(
        itemId: String,
        expectedName: String?,
        image: ItemImage
    ): ItemImageUpdateResult = error("Unexpected image update")

    override fun updateItem(itemId: String, edit: ItemEdit): ItemWrite = error("Unexpected edit")

    override fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite =
        error("Unexpected status update")

    override fun deleteItemQueued(itemId: String): ItemWrite = error("Unexpected deletion")
  }

  private companion object {
    const val TIMEOUT = 10_000L
  }
}
