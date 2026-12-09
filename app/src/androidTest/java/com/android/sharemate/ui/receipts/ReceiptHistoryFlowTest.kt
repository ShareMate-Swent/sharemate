// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.sharemate.R
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.finance.HouseholdFinanceRepository
import com.android.sharemate.model.finance.HouseholdFinanceSnapshot
import com.android.sharemate.model.finance.Settlement
import com.android.sharemate.model.finance.SharedExpense
import com.android.sharemate.model.item.*
import com.android.sharemate.model.profile.UserProfile
import com.android.sharemate.model.profile.UserProfileRepository
import com.android.sharemate.model.receipt.*
import com.android.sharemate.model.staging.AndroidInventorySubmissionStore
import com.android.sharemate.model.staging.InventorySubmissionStore
import com.android.sharemate.model.staging.ReceiptCorrection
import com.android.sharemate.model.staging.ReceiptDetails
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.staging.StagedItemEditTestTags
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.utils.FirebaseEmulator
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** How long the fake expense call takes: longer than leaving the receipt screen. */
private const val SLOW_RECORDING_MS = 300L

@RunWith(AndroidJUnit4::class)
class ReceiptHistoryFlowTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @Before
  fun configureFirebaseBeforeOpeningHistory() {
    FirebaseEmulator.auth
    FirebaseEmulator.firestore
  }

  @Test
  fun twoDraftCardsOpenTheirOwnReviewedItems() {
    val owner = UUID.randomUUID().toString()
    val household = UUID.randomUUID().toString()
    val store: InventorySubmissionStore = AndroidInventorySubmissionStore(compose.activity)
    val firstId = UUID.randomUUID().toString()
    val secondId = UUID.randomUUID().toString()
    val scanTime = System.currentTimeMillis()
    val photo = File(compose.activity.filesDir, "receipt-history-demo.jpg")
    InstrumentationRegistry.getInstrumentation()
        .context
        .assets
        .open("receipts/inge-migros-receipt.jpg")
        .use { input -> photo.outputStream().use(input::copyTo) }
    val photoUri = Uri.fromFile(photo).toString()
    runBlocking {
      store.save(
          InventorySubmission(
              firstId, owner, household, listOf(StagedItem("a", "Apple", 1, 100)), draft = true))
      store.saveDetails(ReceiptDetails(firstId, owner, household, photoUri, scanTime - 86_400_000L))
      store.save(
          InventorySubmission(
              secondId, owner, household, listOf(StagedItem("b", "Bread", 2, 300)), draft = true))
      store.saveDetails(ReceiptDetails(secondId, owner, household, photoUri, scanTime))
    }
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            itemRepository = UnusedItems,
            userId = owner,
            householdId = household,
            sharedHousehold = true,
            expenseRepository = UnusedReceiptExpenses,
            receiptCloudRepository =
                object : ReceiptCloudRepository {
                  override fun observe(
                      ownerId: String,
                      householdId: String
                  ): Flow<List<ReceiptCloudEntry>> = flow {
                    throw ReceiptCloudPermanentException(IllegalStateException("Access revoked"))
                  }
                })
      }
    }

    historyCard(firstId, 2).assertExists()
    compose.onNodeWithTag(ReceiptHistoryTestTags.SYNC_ERROR).assertIsDisplayed()
    compose
        .onAllNodesWithText(compose.activity.getString(R.string.receipt_sync_failed))
        .assertCountEquals(1)
    historyCard(secondId, 2).performClick()
    compose.reviewFromDetailIfShown()
    compose.onNodeWithTag(ReceiptHistoryTestTags.VIEW_PHOTO).performClick()
    compose.onNodeWithTag(ReceiptHistoryTestTags.PHOTO_EXPANDED).assertIsDisplayed()
    saveScreenshot("receipt-photo-large.png", ReceiptHistoryTestTags.PHOTO_EXPANDED)
    compose.onNodeWithTag(ReceiptHistoryTestTags.PHOTO_EXPANDED).performClick()
    compose.onNodeWithTag(ReceiptHistoryTestTags.PHOTO_EXPANDED).assertDoesNotExist()
    compose.onNodeWithText("Bread").assertIsDisplayed()
    saveScreenshot("receipt-review.png")
    compose.onNodeWithTag(StagingTestTags.BACK).performClick()
    compose.onNodeWithTag("receipt_save_draft").assertDoesNotExist()
    historyCard(firstId, 2).assertExists()
    saveScreenshot("receipt-history.png")
    historyCard(firstId, 2).performClick()
    compose.reviewFromDetailIfShown()
    compose.onNodeWithText("Apple").assertIsDisplayed()
  }

  @Test
  fun savedAndPendingReceiptsShowTheirOwnStatusAndCanBeViewed() {
    val owner = UUID.randomUUID().toString()
    val household = UUID.randomUUID().toString()
    val store: InventorySubmissionStore = AndroidInventorySubmissionStore(compose.activity)
    val savedId = UUID.randomUUID().toString()
    val pendingId = UUID.randomUUID().toString()
    val scanTime = System.currentTimeMillis()
    runBlocking {
      store.save(
          InventorySubmission(savedId, owner, household, listOf(StagedItem("a", "Apple", 1, 100))))
      store.saveDetails(ReceiptDetails(savedId, owner, household, "", scanTime, scanTime))
      store.save(
          InventorySubmission(
              pendingId, owner, household, listOf(StagedItem("b", "Bread", 1, 200))))
      store.saveDetails(ReceiptDetails(pendingId, owner, household, "", scanTime))
    }
    val pendingItems =
        object : ItemRepository by UnusedItems {
          override fun addItems(submission: InventorySubmission): ItemWrite =
              ItemWrite.Queued(CompletableDeferred())
        }
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            itemRepository = pendingItems,
            userId = owner,
            householdId = household,
            sharedHousehold = true,
            expenseRepository = UnusedReceiptExpenses,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }

    val saved = compose.activity.getString(R.string.receipt_status_saved)
    val pending = compose.activity.getString(R.string.receipt_badge_pending)
    val offline = compose.activity.getString(R.string.receipt_badge_offline)
    historyCard(savedId, 2).assert(hasText(saved))
    // Connectivity varies on the emulator; either compact pending badge must remain unsaved.
    historyCard(pendingId, 2).assert(hasText(pending) or hasText(offline)).performClick()
    compose.reviewFromDetailIfShown()
    compose.onNodeWithText("Bread").assertIsDisplayed()
    compose.onNodeWithTag(StagingTestTags.BACK).performClick()
    historyCard(savedId, 2).performClick()
    compose.reviewFromDetailIfShown()
    compose.onNodeWithText("Apple").assertIsDisplayed()
  }

  @Test
  fun emptyHistoryExposesScanAndBalancesActions() {
    val balancesOpened = booleanArrayOf(false)
    val owner = UUID.randomUUID().toString()
    val household = UUID.randomUUID().toString()
    val ledger = MutableStateFlow(HouseholdFinanceSnapshot(household, emptyList(), emptyList()))
    val finances =
        object : HouseholdFinanceRepository {
          override fun observeHouseholdFinances(householdId: String) = ledger

          override suspend fun recordSettlement(settlement: Settlement): Settlement =
              error("No settlement expected")

          override suspend fun retrySettlement(settlement: Settlement) =
              error("No settlement expected")

          override suspend fun setSettlementVoided(settlement: Settlement, voided: Boolean) =
              error("No settlement expected")
        }
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            itemRepository = UnusedItems,
            userId = owner,
            householdId = household,
            sharedHousehold = true,
            showBalances = true,
            financeRepository = finances,
            onOpenBalances = { balancesOpened[0] = true },
            expenseRepository = UnusedReceiptExpenses,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    compose
        .onNodeWithText(compose.activity.getString(R.string.scan_receipt), substring = true)
        .performClick()
    compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).assertDoesNotExist()
    compose.onNodeWithTag("receipt_back").performClick()
    compose.onNodeWithTag(com.android.sharemate.ui.finance.BalancesTestTags.ENTRY).performClick()
    compose.runOnIdle { assertTrue(balancesOpened[0]) }
    waitForBalance(compose.activity.getString(R.string.receipt_balance_settled))
    compose.runOnIdle {
      ledger.value =
          HouseholdFinanceSnapshot(
              household,
              listOf(SharedExpense("debt", household, "other", 300, mapOf(owner to 300L))),
              emptyList())
    }
    waitForBalance(compose.activity.getString(R.string.receipt_balance_owe, "3.00"))
    compose.runOnIdle {
      ledger.value =
          HouseholdFinanceSnapshot(
              household,
              listOf(SharedExpense("credit", household, owner, 500, mapOf("other" to 500L))),
              emptyList())
    }
    waitForBalance(compose.activity.getString(R.string.receipt_balance_credit, "5.00"))
  }

  @Test
  fun receiptOptionOfTheAddButtonOpensTheReceiptPhotoOnceAndReportsItsCancel() {
    var handled = 0
    var cancelled = 0
    // Like the app, the request comes once the screen shows, and ends once it is handled.
    val requested = mutableStateOf(false)
    // Created once: new ids on each recomposition would reset the screen and its photo.
    val owner = UUID.randomUUID().toString()
    val household = UUID.randomUUID().toString()
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            itemRepository = UnusedItems,
            userId = owner,
            householdId = household,
            sharedHousehold = true,
            expenseRepository = UnusedReceiptExpenses,
            receiptCloudRepository = UnusedReceiptCloud,
            scanReceiptRequested = requested.value,
            onScanReceiptRequestHandled = {
              handled++
              requested.value = false
            },
            onScanReceiptCancelled = {
              cancelled++
              // Opened on Receipts itself: the app stays on it.
              false
            })
      }
    }
    compose.onNodeWithText(compose.activity.getString(R.string.scan_receipt)).assertIsDisplayed()
    compose.runOnIdle { requested.value = true }
    compose.onNodeWithTag(ReceiptDashboardTestTags.BACK).assertIsDisplayed().performClick()
    compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).assertDoesNotExist()
    compose.runOnIdle {
      assertEquals(1, handled)
      assertEquals(1, cancelled)
    }
    // The receipts screen's own scan button is not the add button: no way back to report.
    compose.onNodeWithText(compose.activity.getString(R.string.scan_receipt)).performClick()
    compose.onNodeWithTag(ReceiptDashboardTestTags.BACK).performClick()
    compose.runOnIdle { assertEquals(1, cancelled) }
  }

  @Test
  fun receiptOptionOfTheAddButtonOpensThePhotoOnAReceiptsDetails() {
    val owner = UUID.randomUUID().toString()
    val household = UUID.randomUUID().toString()
    val id = UUID.randomUUID().toString()
    val rows = listOf(StagedItem("a", "Apple", 1, 100))
    val store = AndroidInventorySubmissionStore(compose.activity)
    runBlocking { store.save(InventorySubmission(id, owner, household, rows, draft = true)) }
    var cancelled = 0
    val requested = mutableStateOf(false)
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            itemRepository = UnusedItems,
            userId = owner,
            householdId = household,
            sharedHousehold = true,
            expenseRepository = UnusedReceiptExpenses,
            receiptCloudRepository = UnusedReceiptCloud,
            scanReceiptRequested = requested.value,
            onScanReceiptRequestHandled = { requested.value = false },
            onScanReceiptCancelled = {
              cancelled++
              false
            })
      }
    }
    historyCard(id).performClick()
    compose.reviewFromDetailIfShown()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertIsDisplayed()

    // The add button asks for a scan while the receipt's details are open.
    compose.runOnIdle { requested.value = true }
    compose.onNodeWithTag(ReceiptDashboardTestTags.BACK).assertIsDisplayed().performClick()
    compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).assertDoesNotExist()
    // Opened on Receipts itself: the details are still open.
    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertIsDisplayed()
    compose.runOnIdle { assertEquals(1, cancelled) }
  }

  @Test
  fun confirmingDraftReturnsToHistoryAndPersistsReviewedRows() {
    confirmDraft(sharedHousehold = true)
  }

  @Test
  fun privateDraftConfirmsWithoutExpenseSharing() {
    confirmDraft(sharedHousehold = false)
  }

  private fun confirmDraft(sharedHousehold: Boolean) {
    val owner = UUID.randomUUID().toString()
    val household = UUID.randomUUID().toString()
    val id = UUID.randomUUID().toString()
    val rows = listOf(StagedItem("a", "Apple", 1, 100))
    val store = AndroidInventorySubmissionStore(compose.activity)
    runBlocking { store.save(InventorySubmission(id, owner, household, rows, draft = true)) }
    val submitted = mutableListOf<InventorySubmission>()
    val repository =
        object : ItemRepository by UnusedItems {
          override fun addItems(submission: InventorySubmission): ItemWrite {
            submitted += submission
            return ItemWrite.Queued(CompletableDeferred())
          }
        }
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            repository,
            owner,
            household,
            sharedHousehold = sharedHousehold,
            expenseRepository = UnusedReceiptExpenses,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    historyCard(id).performClick()
    compose.reviewFromDetailIfShown()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    historyCard(id)
    compose.runOnIdle {
      org.junit.Assert.assertEquals(rows, submitted.single().items)
      org.junit.Assert.assertEquals(id, submitted.single().id)
      org.junit.Assert.assertNull(submitted.single().expense)
      assertEquals(
          if (sharedHousehold) ItemSharing.SHARED else ItemSharing.PERSONAL,
          submitted.single().sharing)
    }
    runBlocking { org.junit.Assert.assertFalse(store.list(owner, household).single().draft) }
  }

  @Test
  fun allExcludedSharedDraftSavesWithoutOpeningExpenseSharing() {
    val fixture = WorkflowFixture(draft = true, allExcluded = true)
    fixture.open()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    fixture.awaitHistory()
    val saved = fixture.retained()
    assertEquals(fixture.id, saved.id)
    assertTrue(saved.allRowsExcluded)
    assertNull(saved.expense)
    assertEquals(0, fixture.recorded)
  }

  @Test
  fun unchangedSavedReceiptRemainsEditableWithoutNotice() {
    val fixture = WorkflowFixture(draft = false)
    fixture.open()

    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertIsEnabled()
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("Local title")
    compose.onNodeWithText("Local title").assertIsDisplayed()
    assertNoReceiptChangeNotice()
  }

  @Test
  fun newerRemoteRevisionLocksSavedReceiptAndWarnsAboutUnsavedChanges() {
    val remote = MutableStateFlow<List<ReceiptCloudEntry>>(emptyList())
    val cloud =
        object : ReceiptCloudRepository {
          override fun observe(
              ownerId: String,
              householdId: String
          ): Flow<List<ReceiptCloudEntry>> = remote
        }
    val fixture = WorkflowFixture(draft = false, receiptCloud = cloud)
    fixture.open()
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("Unsaved title")
    val details = fixture.details()
    remote.value =
        listOf(
            ReceiptCloudEntry(
                fixture.retained(),
                details.copy(title = "Remote title", revision = details.revision + 1)))

    val notice = compose.activity.getString(R.string.receipt_reopen_changed_unsaved)
    compose.waitUntil(10_000) {
      compose.onAllNodesWithText(notice).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText(notice).assertIsDisplayed()
    compose.onNodeWithTag(StagingTestTags.ADD).assertIsNotEnabled()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertIsNotEnabled()
    compose
        .onNode(hasTestTag(ReceiptHistoryTestTags.TITLE) and hasSetTextAction())
        .assertDoesNotExist()

    compose.onNodeWithTag(StagingTestTags.BACK).performClick()
    fixture.awaitHistory()
    compose.onNodeWithTag("receipt_save_draft").assertDoesNotExist()
    fixture.open()
    compose.onNodeWithText("Remote title").assertIsDisplayed()
    assertNoReceiptChangeNotice()
    assertEquals(0, fixture.corrected)
  }

  @Test
  fun allExcludedSavedReceiptCanBeCorrectedFromBothSaveActions() {
    val fixture = WorkflowFixture(draft = false, allExcluded = true)
    fixture.open()
    val baseRevision = fixture.details().revision
    val history =
        compose.runOnIdle {
          ViewModelProvider(compose.activity)[
              "receipt-history_${fixture.viewer}_${fixture.home}",
              ReceiptHistoryViewModel::class.java]
        }
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("First correction")
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    val saved = compose.activity.getString(R.string.receipt_status_saved)
    compose.waitUntil(10_000) {
      history.receipts.value.any {
        it.submission.id == fixture.id && it.details?.revision == baseRevision + 1
      } &&
          compose
              .onAllNodesWithTag(ReceiptHistoryTestTags.TITLE)
              .fetchSemanticsNodes()
              .isNotEmpty() &&
          compose.onAllNodesWithText(saved).fetchSemanticsNodes().isNotEmpty()
    }
    assertNoReceiptChangeNotice()
    fixture.awaitHistory()
    assertEquals(1, fixture.corrected)
    assertEquals("First correction", fixture.details().title)
    fixture.open()
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("Second correction")
    fixture.backAndKeep()
    assertEquals(2, fixture.corrected)
    assertEquals("Second correction", fixture.details().title)
    assertTrue(fixture.retained().allRowsExcluded)
    assertNull(fixture.retained().expense)
  }

  @Test
  fun allExcludedCorrectionShowsFailureWhileMembersAreUnavailable() {
    val fixture = WorkflowFixture(draft = false, allExcluded = true, membersAvailable = false)
    fixture.open()
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("Unsaved change")
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose
        .onNodeWithText(compose.activity.getString(R.string.receipt_save_changes_failed))
        .assertIsDisplayed()
    assertEquals(0, fixture.corrected)
    assertEquals("Groceries", fixture.details().title)
    saveScreenshot("receipt-save-changes-failed.png")

    fixture.backAndKeep(waitForHistory = false)
    compose
        .onNodeWithText(compose.activity.getString(R.string.receipt_exit_failed))
        .assertIsDisplayed()
    assertEquals(0, fixture.corrected)
  }

  @Test
  fun peerSeesWhyTheyCannotRemoveTheSharedCharge() {
    val fixture = WorkflowFixture(draft = false, asPeer = true)
    fixture.open()
    // Rows are deleted from their "Edit item" dialog.
    compose.onNodeWithTag(StagingTestTags.item("milk")).performScrollTo().performClick()
    compose.onNodeWithTag(StagedItemEditTestTags.DELETE).performClick()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    val message = compose.activity.getString(R.string.receipt_only_owner_remove_charge)
    compose.onNodeWithText(message).assertIsDisplayed()
    fixture.backAndKeep(waitForHistory = false)
    compose.onNode(hasText(message) and hasAnyAncestor(isDialog())).assertIsDisplayed()
    assertEquals(0, fixture.corrected)
    assertEquals(100L, fixture.retained().expense?.totalAmountCents)
  }

  @Test
  fun peerSeesWhyTheyCannotRestoreTheSharedCharge() {
    val fixture = WorkflowFixture(draft = false, allExcluded = true, asPeer = true)
    fixture.open()
    compose.onNodeWithTag(StagingTestTags.costSharing("milk")).performClick()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    val message = compose.activity.getString(R.string.receipt_only_owner_restore_charge)
    // Pinned above "Confirm purchase": shown without scrolling.
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.OWNER_ONLY)
        .assertIsDisplayed()
        .assertTextEquals(message)
    compose.onNodeWithTag(StagingTestTags.PAYER).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.participant(fixture.viewer)).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.PURCHASE_ERROR).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE).assertIsNotEnabled()
    assertEquals(0, fixture.corrected)
    assertNull(fixture.retained().expense)
    saveScreenshot("receipt-restore-peer.png")
  }

  @Test
  fun peerCannotRestoreTheSharedChargeByAddingASharedItem() {
    val fixture = WorkflowFixture(draft = false, allExcluded = true, asPeer = true)
    fixture.open()
    compose.onNodeWithTag(StagingTestTags.ADD).performClick()
    compose.onNodeWithTag(StagedItemEditTestTags.NAME).performTextReplacement("Bread")
    compose.onNodeWithTag(StagedItemEditTestTags.PRICE).performTextReplacement("2.50")
    compose.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
    compose.onNodeWithText("Bread").performScrollTo().assertIsDisplayed()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()

    val message = compose.activity.getString(R.string.receipt_only_owner_restore_charge)
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.OWNER_ONLY)
        .assertIsDisplayed()
        .assertTextEquals(message)
    compose.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE).assertIsNotEnabled()
    assertEquals(0, fixture.corrected)
    assertNull(fixture.retained().expense)
  }

  @Test
  fun ownerCanRestoreTheSharedCharge() {
    val fixture = WorkflowFixture(draft = false, allExcluded = true)
    fixture.open()
    compose.onNodeWithTag(StagingTestTags.costSharing("milk")).performClick()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()

    compose
        .onNodeWithTag(StagingTestTags.PAYER)
        .assertIsNotEnabled()
        .assertTextContains(compose.activity.getString(R.string.household_members_you))
    val participant = compose.onNodeWithTag(StagingTestTags.participant(fixture.owner))
    participant.assertIsOff()
    val validation = compose.activity.getString(R.string.purchase_no_participants)
    compose.onNodeWithText(validation).performScrollTo().assertIsDisplayed()
    val save = compose.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE)
    save.assertIsNotEnabled()
    participant.performScrollTo().performClick()
    compose.onNodeWithText(validation).assertDoesNotExist()
    save.assertIsEnabled()
    saveScreenshot("receipt-restore-owner.png")
    save.performClick()

    compose.waitUntil(10_000) { fixture.retained().expense?.totalAmountCents == 100L }
    assertEquals(1, fixture.corrected)
    assertEquals(fixture.owner, fixture.retained().expense?.paidBy)
    assertEquals(mapOf(fixture.owner to 100L), fixture.retained().expense?.shares)
  }

  @Test
  fun rejectedReceiptCanBeRetriedFromReview() {
    val owner = UUID.randomUUID().toString()
    val household = UUID.randomUUID().toString()
    val id = UUID.randomUUID().toString()
    val rows = listOf(StagedItem("a", "Apple", 1, 100))
    val store = AndroidInventorySubmissionStore(compose.activity)
    runBlocking { store.save(InventorySubmission(id, owner, household, rows)) }
    var attempts = 0
    val status = kotlinx.coroutines.flow.MutableStateFlow(InventorySubmissionStatus.MISSING)
    val repository =
        object : ItemRepository by UnusedItems {
          override fun observeSubmission(submission: InventorySubmission) = status

          override fun addItems(submission: InventorySubmission): ItemWrite {
            attempts++
            status.value = InventorySubmissionStatus.PENDING
            return ItemWrite.Queued(CompletableDeferred())
          }
        }
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            repository,
            owner,
            household,
            sharedHousehold = true,
            expenseRepository = UnusedReceiptExpenses,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    historyCard(id).performClick()
    compose.reviewFromDetailIfShown()
    val retry = compose.activity.getString(R.string.receipt_sync_retry)
    compose.onNodeWithText(retry).performClick()
    compose.waitUntil(5_000) { attempts == 1 }
    compose
        .onNodeWithText(compose.activity.getString(R.string.receipt_sync_pending))
        .assertIsDisplayed()
    compose.runOnIdle { org.junit.Assert.assertEquals(1, attempts) }
  }

  /** Starts a scan from the "Scan barcode" button next to "Add item". */
  private fun openBarcodeScanner() {
    compose
        .onNodeWithTag(StagedItemEditTestTags.SCAN_BARCODE)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    compose.onNodeWithTag(StagedItemEditTestTags.DIALOG).assertDoesNotExist()
  }

  @Test
  fun realReceiptEditorAddsBarcodeProductAndKeepsItsEnteredPrice() {
    var scans = 0
    val fixture =
        WorkflowFixture(
            draft = true,
            barcodeScanner =
                com.android.sharemate.model.barcode.BarcodeScanner {
                  scans++
                  com.android.sharemate.model.barcode.BarcodeScanResult.Found("1234567890123")
                },
            catalog =
                object : com.android.sharemate.model.product.ProductCatalogRepository {
                  override suspend fun lookupByBarcode(barcode: String) =
                      com.android.sharemate.model.product.ProductLookupResult.Found(
                          com.android.sharemate.model.product.ProductDetails(
                              barcode, "Barcode oats", null))
                },
        )
    fixture.open()
    compose.onNodeWithTag(ReceiptHistoryTestTags.VIEW_PHOTO).assertDoesNotExist()
    openBarcodeScanner()
    compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).performScrollTo().performClick()
    assertEquals(0, scans)
    openBarcodeScanner()
    val directory = File(compose.activity.cacheDir, "test-fixtures").apply { mkdirs() }
    val input = File.createTempFile("barcode-review", ".png", directory)
    val sourceUri =
        androidx.core.content.FileProvider.getUriForFile(
            compose.activity, "${compose.activity.packageName}.test-fixtures", input)
    try {
      val bitmap =
          android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
      input.outputStream().use {
        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
      }
      bitmap.recycle()
      val photo =
          androidx.lifecycle
              .ViewModelProvider(compose.activity)[
                  "receipt-barcode-photo_${fixture.owner}_${fixture.home}",
                  com.android.sharemate.ui.photo.PhotoPickerViewModel::class.java]
      compose.runOnIdle { photo.select(sourceUri.toString()) }
      compose.waitUntil(10_000) {
        !photo.state.value.busy && (photo.state.value.selection != null || photo.state.value.failed)
      }
      org.junit.Assert.assertFalse("Barcode photo import failed", photo.state.value.failed)
      org.junit.Assert.assertNotNull(photo.state.value.selection)
      compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
      compose.waitUntil(10_000) { !photo.state.value.visible }
      // The appended row can be outside the lazy list's viewport on smaller screens.
      compose
          .onNodeWithTag(StagingTestTags.LIST)
          .performScrollTo()
          .performScrollToNode(hasText("Barcode oats"))
      compose.onNodeWithText("Barcode oats").performClick()
      compose.onNodeWithTag(StagedItemEditTestTags.PRICE).performTextReplacement("2.50")
      compose.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
      fixture.backAndKeep()
      val added = fixture.retained().items.single { it.name == "Barcode oats" }
      assertEquals(250L, added.priceCents)
      assertEquals(1, scans)
      fixture.open()
      compose
          .onNodeWithTag(StagingTestTags.LIST)
          .performScrollTo()
          .performScrollToNode(hasText("Barcode oats"))
      compose.onNodeWithText("Barcode oats").assertIsDisplayed()
    } finally {
      input.delete()
    }
  }

  @Test
  fun draftWithoutMetadataOrProfilesCanStillKeepLocalEdits() {
    val fixture = WorkflowFixture(draft = true, metadata = false, purchaseServices = false)
    fixture.open()
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("Recovered draft")
    fixture.backAndKeep()
    assertEquals("Recovered draft", fixture.details().title)
    assertTrue(fixture.retained().draft)
    assertEquals("Milk", fixture.retained().items.single().name)
    assertEquals(0, fixture.recorded)
    assertTrue(fixture.details().draftParticipants.isEmpty())
  }

  @Test
  fun savedReceiptWithoutProfilesKeepsRejectedEditsLocal() {
    val fixture = WorkflowFixture(draft = false, purchaseServices = false)
    fixture.open()
    compose.onNodeWithText("Milk").performClick()
    compose.onNodeWithTag(StagedItemEditTestTags.PRICE).performTextReplacement("2.50")
    compose.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
    fixture.backAndKeep(waitForHistory = false)
    compose.onNodeWithTag("receipt_save_draft").assertIsDisplayed()
    assertEquals(100L, fixture.retained().expense?.totalAmountCents)
    assertEquals(0, fixture.corrected)
    compose.onNodeWithTag("receipt_discard").performClick()
    fixture.awaitHistory()
    assertEquals(100L, fixture.retained().items.single().priceCents)
  }

  @Test
  fun reviewClosesWhileAReceiptCorrectionIsStillSubmitting() {
    val fixture = WorkflowFixture(draft = false, allExcluded = true)
    val finishCorrection = CompletableDeferred<Unit>()
    fixture.finishCorrection = finishCorrection
    fixture.open()
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.TITLE)
        .performTextReplacement("Corrected groceries")
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose.waitUntil(10_000) { fixture.corrected == 1 }

    try {
      fixture.awaitHistory()
      assertEquals(0, fixture.deleted)
      // Leaving cancels the in-process call; the journal keeps the correction for the worker.
      assertEquals("Corrected groceries", fixture.pendingCorrection().title)
    } finally {
      finishCorrection.complete(Unit)
    }
  }

  @Test
  fun failedDeletionKeepsReceiptOpenAndCanBeRetried() {
    val fixture = WorkflowFixture(draft = false)
    val finishDeletion = CompletableDeferred<Unit>()
    fixture.finishDeletion = finishDeletion
    fixture.failFirstDeletion = true
    fixture.open()
    confirmReceiptDeletion()
    compose.waitUntil(10_000) { fixture.deleted == 1 }
    try {
      confirmReceiptDeletion()
      compose.onNodeWithText("Milk").assertIsDisplayed()
      assertEquals(1, fixture.deleted)
    } finally {
      finishDeletion.complete(Unit)
    }
    compose.waitUntil(10_000) {
      compose
          .onAllNodesWithText(compose.activity.getString(R.string.receipt_save_changes_failed))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    assertEquals(fixture.id, fixture.retained().id)

    confirmReceiptDeletion()
    compose.waitUntil(10_000) {
      compose.onAllNodesWithText("No receipts yet").fetchSemanticsNodes().isNotEmpty()
    }
    assertEquals(2, fixture.deleted)
    assertTrue(
        runBlocking { fixture.store.loadById(fixture.owner, fixture.home, fixture.id) } == null)
  }

  @Test
  fun editedDraftKeepsItsStatusUntilThePurchaseIsConfirmed() {
    val fixture = WorkflowFixture(draft = true)
    fixture.open()
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("Weekend groceries")
    fixture.backAndKeep()
    assertTrue(fixture.retained().draft)
    assertEquals("Weekend groceries", fixture.details().title)
    fixture.open()
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("Discarded title")
    compose.onNodeWithTag(StagingTestTags.BACK).performClick()
    compose.onNodeWithTag("receipt_discard").performClick()
    fixture.awaitHistory()
    assertEquals("Weekend groceries", fixture.details().title)
    fixture.open()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose
        .onNodeWithTag(StagingTestTags.participant(fixture.owner))
        .performScrollTo()
        .performClick()
    compose.onNodeWithTag(StagingTestTags.BACK).performClick()
    fixture.backAndKeep()
    assertTrue(fixture.retained().draft)
    assertEquals(setOf(fixture.owner), fixture.details().draftParticipants)
    fixture.open()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose.onNodeWithTag("staging_confirm_purchase").performClick()
    fixture.awaitHistory()
    assertTrue(!fixture.retained().draft)
    // The list opens as soon as the inventory is queued; the slow recording outlives the screen
    // and stores the expense as CONFIRMED after the history shows, so wait for that last write.
    compose.waitUntil(10_000) { fixture.retained().expenseProgress == ExpenseProgress.CONFIRMED }
    assertEquals(1, fixture.recorded)
  }

  @Test
  fun savedReceiptExitsUnchangedCanBeRenamedAndDeleted() {
    val fixture = WorkflowFixture(draft = false)
    fixture.open()
    compose.onNodeWithTag(StagingTestTags.BACK).performClick()
    fixture.awaitHistory()
    compose.onNodeWithTag("receipt_save_draft").assertDoesNotExist()
    fixture.open()
    compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE).performTextReplacement("Renamed groceries")
    fixture.backAndKeep()
    assertEquals(1, fixture.corrected)
    assertEquals("Renamed groceries", fixture.details().title)
    fixture.open()
    compose.onNodeWithContentDescription("More receipt actions").performClick()
    compose.onNodeWithText("Delete receipt").performClick()
    compose.onNodeWithText("Cancel").performClick()
    compose.onNodeWithText("Milk").assertIsDisplayed()
    compose.onNodeWithContentDescription("More receipt actions").performClick()
    compose.onNodeWithText("Delete receipt").performClick()
    compose.onNodeWithText("Are you sure you want to delete this receipt?").assertIsDisplayed()
    compose.onNodeWithText("Delete").performClick()
    compose.waitUntil(10_000) {
      compose.onAllNodesWithText("No receipts yet").fetchSemanticsNodes().isNotEmpty()
    }
    assertEquals(1, fixture.deleted)
    assertTrue(
        runBlocking { fixture.store.loadById(fixture.owner, fixture.home, fixture.id) } == null)
  }

  @Test
  fun savedReceiptRetriesItsCorrectionWithoutBecomingADraft() {
    val fixture = WorkflowFixture(draft = false)
    fixture.open()
    compose.onNodeWithText("Milk").performClick()
    compose.onNodeWithTag(StagedItemEditTestTags.PRICE).performTextReplacement("2.50")
    compose.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.TITLE)
        .performTextReplacement("Corrected groceries")
    fixture.failFirstCorrection = true
    fixture.backAndKeep(waitForHistory = false)
    compose.waitUntil(10_000) { fixture.corrected == 1 }
    // The journaled correction no longer keeps the user on the review: back on the list, the
    // correction stays journaled for the worker, with the same payload and no draft.
    fixture.awaitHistory()
    assertEquals(1, fixture.corrected)
    assertEquals("Corrected groceries", fixture.pendingCorrection().title)
    assertEquals(250L, fixture.pendingCorrection().replacement.expense?.totalAmountCents)
    assertTrue(!fixture.retained().draft)
  }

  @Test
  fun savedReceiptRejectsZeroTotalAndCanSaveAValidCorrection() {
    val fixture = WorkflowFixture(draft = false)
    fixture.open()
    compose.onNodeWithText("Milk").performClick()
    compose.onNodeWithTag(StagedItemEditTestTags.PRICE).performTextReplacement("0.00")
    compose.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
    fixture.backAndKeep(waitForHistory = false)
    compose.onNodeWithTag("receipt_save_draft").assertIsDisplayed()
    assertEquals(0, fixture.corrected)
    androidx.test.espresso.Espresso.pressBack()
    compose.onNodeWithText("Milk").performClick()
    compose.onNodeWithTag(StagedItemEditTestTags.PRICE).performTextReplacement("3.00")
    compose.onNodeWithTag(StagedItemEditTestTags.SAVE).performClick()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    // Finish the correction between frames: Compose can observe CONFIRMED both before and after it.
    compose.onNodeWithTag("staging_confirm_purchase").assertExists()
    compose.mainClock.autoAdvance = false
    try {
      compose.onNodeWithTag("staging_confirm_purchase").performClick()
      compose.waitUntil(10_000) {
        fixture.corrected == 1 && fixture.retained().expense?.totalAmountCents == 300L
      }
    } finally {
      compose.mainClock.autoAdvance = true
    }
    fixture.awaitHistory()
    assertEquals(1, fixture.corrected)
    assertEquals(300L, fixture.retained().expense?.totalAmountCents)
  }

  @Test
  fun newScanCanExitEmptyKeepAPhotoDraftOrDiscardItsReviewedItems() {
    val fixture = WorkflowFixture(draft = true, seed = false)
    val scanLabel = compose.activity.getString(R.string.scan_receipt)
    compose.onNodeWithText(scanLabel).performClick()
    compose.onNodeWithTag("receipt_back").performClick()
    compose.onNodeWithText("No receipts yet").assertIsDisplayed()
    compose.onNodeWithTag("receipt_save_draft").assertDoesNotExist()
    val directory = File(compose.activity.cacheDir, "test-fixtures").apply { mkdirs() }
    val input = File(directory, "workflow-${fixture.id}.jpg")
    val sourceUri =
        androidx.core.content.FileProvider.getUriForFile(
            compose.activity, "${compose.activity.packageName}.test-fixtures", input)
    InstrumentationRegistry.getInstrumentation()
        .context
        .assets
        .open("receipts/inge-migros-receipt.jpg")
        .use { source -> input.outputStream().use(source::copyTo) }
    try {
      val photo =
          androidx.lifecycle
              .ViewModelProvider(compose.activity)
              .get(
                  "receipt-photo_${fixture.owner}_${fixture.home}",
                  PhotoPickerViewModel::class.java)
      fun selectPhoto() {
        compose.onNodeWithText(scanLabel).performClick()
        compose.runOnIdle { photo.select(sourceUri.toString()) }
        compose.waitUntil(10_000) { photo.state.value.selection != null && !photo.state.value.busy }
      }
      selectPhoto()
      compose.onNodeWithTag("receipt_back").performClick()
      compose.onNodeWithTag("receipt_save_draft").performClick()
      compose.waitUntil(20_000) { !photo.state.value.visible }
      val drafts = runBlocking { fixture.store.list(fixture.owner, fixture.home) }
      assertEquals(1, drafts.size)
      assertTrue(drafts.single().draft)
      val blank = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
      try {
        input.outputStream().use { blank.compress(Bitmap.CompressFormat.PNG, 100, it) }
      } finally {
        blank.recycle()
      }
      selectPhoto()
      compose.onNodeWithTag("receipt_back").performClick()
      compose.onNodeWithTag("receipt_save_draft").performClick()
      compose.waitUntil(20_000) { !photo.state.value.visible }
      val kept = runBlocking { fixture.store.list(fixture.owner, fixture.home) }
      assertEquals(2, kept.size)
      assertTrue(kept.any { it.items.isEmpty() })
      InstrumentationRegistry.getInstrumentation()
          .context
          .assets
          .open("receipts/inge-migros-receipt.jpg")
          .use { source -> input.outputStream().use(source::copyTo) }
      selectPhoto()
      compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
      compose.waitUntil(20_000) {
        compose.onAllNodesWithTag(StagingTestTags.BACK).fetchSemanticsNodes().isNotEmpty()
      }
      compose.onNodeWithTag(StagingTestTags.BACK).performClick()
      compose.onNodeWithText("Save as draft").assertIsDisplayed()
      compose.onNodeWithTag("receipt_discard").performClick()
      compose.waitUntil(10_000) {
        compose.onAllNodesWithText(scanLabel).fetchSemanticsNodes().isNotEmpty()
      }
      assertEquals(
          kept.map { it.id },
          runBlocking { fixture.store.list(fixture.owner, fixture.home) }.map { it.id })
      selectPhoto()
      compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
      compose.waitUntil(20_000) {
        compose.onAllNodesWithTag(StagingTestTags.BACK).fetchSemanticsNodes().isNotEmpty()
      }
      compose.onNodeWithTag(StagingTestTags.BACK).performClick()
      compose.onNodeWithTag("receipt_save_draft").performClick()
      compose.waitUntil(10_000) {
        compose.onAllNodesWithText(scanLabel).fetchSemanticsNodes().isNotEmpty()
      }
      assertEquals(3, runBlocking { fixture.store.list(fixture.owner, fixture.home) }.size)
    } finally {
      input.delete()
    }
  }

  private fun confirmReceiptDeletion() {
    compose.onNodeWithTag(StagingTestTags.RECEIPT_MORE).performClick()
    compose.onNodeWithTag(StagingTestTags.RECEIPT_DELETE).performClick()
    compose
        .onNodeWithText(compose.activity.getString(R.string.receipt_delete_confirm))
        .performClick()
  }

  private fun waitForBalance(label: String) {
    val balance = compose.onNodeWithText(label)
    compose.waitUntil(10_000) { balance.isDisplayed() }
  }

  private fun historyCard(id: String, count: Int = 1): SemanticsNodeInteraction {
    compose.leaveDetailIfShown()
    compose.waitUntil(10_000) {
      compose.onAllNodesWithTag("receipt_history_list").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag("receipt_history_list").performScrollToIndex(0)
    compose.waitUntil(10_000) {
      compose
          .onAllNodes(
              hasTestTag("receipt_filter_0") and
                  hasText(
                      compose.activity.getString(
                          R.string.receipt_filter_count,
                          compose.activity.getString(R.string.receipt_filter_all),
                          count)))
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    compose
        .onNodeWithTag("receipt_history_list")
        .performScrollToNode(hasTestTag("receipt_card_$id"))
    return compose.onNodeWithTag("receipt_card_$id").assertIsDisplayed()
  }

  @Test
  fun recreatedEditorUsesTheNewTitleAfterRemoteRename() {
    val remote = MutableStateFlow<List<ReceiptCloudEntry>>(emptyList())
    val cloud =
        object : ReceiptCloudRepository {
          override fun observe(ownerId: String, householdId: String) = remote
        }
    val restoration = StateRestorationTester(compose)
    val fixture = WorkflowFixture(draft = false, receiptCloud = cloud, restoration = restoration)
    fixture.open()
    val title = compose.onNodeWithTag(ReceiptHistoryTestTags.TITLE)
    title.performTextReplacement("Unsaved title")
    val details = fixture.details()
    remote.value =
        listOf(
            ReceiptCloudEntry(
                fixture.retained(),
                details.copy(title = "Remote title", revision = details.revision + 1)))
    val warning = compose.activity.getString(R.string.receipt_reopen_changed_unsaved)
    compose.waitUntil(10_000) {
      compose.onAllNodesWithText(warning).fetchSemanticsNodes().isNotEmpty()
    }

    restoration.emulateSavedInstanceStateRestore()

    title.assertTextContains("Remote title")
    compose.onNodeWithText("Unsaved title").assertDoesNotExist()
  }

  private fun assertNoReceiptChangeNotice() {
    listOf(
            R.string.receipt_reopen_changed,
            R.string.receipt_reopen_changed_unsaved,
            R.string.receipt_restored_edits_discarded)
        .forEach { compose.onNodeWithText(compose.activity.getString(it)).assertDoesNotExist() }
  }

  private inner class WorkflowFixture(
      draft: Boolean,
      seed: Boolean = true,
      metadata: Boolean = true,
      purchaseServices: Boolean = true,
      barcodeScanner: com.android.sharemate.model.barcode.BarcodeScanner? = null,
      catalog: com.android.sharemate.model.product.ProductCatalogRepository? = null,
      allExcluded: Boolean = false,
      membersAvailable: Boolean = true,
      asPeer: Boolean = false,
      receiptCloud: ReceiptCloudRepository = UnusedReceiptCloud,
      restoration: StateRestorationTester? = null,
  ) {
    /** One per fixture, like the app's process-wide recordings, so tests never share one. */
    val recordings = ExpenseRecordings(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    val owner = UUID.randomUUID().toString()
    val viewer = if (asPeer) UUID.randomUUID().toString() else owner
    val home = UUID.randomUUID().toString()
    val id = UUID.randomUUID().toString()
    val store = AndroidInventorySubmissionStore(compose.activity)
    var recorded = 0
    var corrected = 0
    var failFirstCorrection = false
    var finishCorrection: CompletableDeferred<Unit>? = null
    var deleted = 0
    var failFirstDeletion = false
    var finishDeletion: CompletableDeferred<Unit>? = null

    init {
      if (seed)
          runBlocking {
            val expense =
                if (draft || allExcluded) null
                else SharedExpense(id, home, owner, 100, mapOf(owner to 100L))
            val rows = listOf(StagedItem("milk", "Milk", 1, 100, includedInExpense = !allExcluded))
            val submission =
                InventorySubmission(
                    id,
                    owner,
                    home,
                    if (asPeer) rows + StagedItem("personal", "Personal", 1, 70, false) else rows,
                    draft,
                    expense,
                    !draft,
                    if (expense == null) ExpenseProgress.QUEUED else ExpenseProgress.CONFIRMED)
            val details =
                ReceiptDetails(id, owner, home, "", System.currentTimeMillis(), title = "Groceries")
            store.save(submission)
            if (metadata) store.saveDetails(details)
            if (asPeer)
                store.cacheShared(viewer, home, listOf(ReceiptCloudEntry(submission, details)))
          }
      val items =
          object : ItemRepository by UnusedItems {
            override fun addItems(submission: InventorySubmission): ItemWrite =
                ItemWrite.Queued(CompletableDeferred(Result.success(Unit)))

            override fun observeSubmission(submission: InventorySubmission) =
                kotlinx.coroutines.flow.flowOf(InventorySubmissionStatus.CONFIRMED)
          }
      val expenses =
          object : ExpenseSubmissionRepository {
            override suspend fun recordExpense(
                expense: SharedExpense,
                submitterId: String
            ): SharedExpense {
              recorded++
              // Slower than leaving the screen, like a real Cloud Function call (issue #627).
              delay(SLOW_RECORDING_MS)
              return expense
            }

            override suspend fun correctReceipt(correction: ReceiptCorrection) {
              corrected++
              finishCorrection?.await()
              if (failFirstCorrection && corrected == 1)
                  throw java.io.IOException("Connection lost")
            }

            override suspend fun deleteReceipt(householdId: String, id: String) {
              deleted++
              finishDeletion?.await()
              if (failFirstDeletion && deleted == 1) throw java.io.IOException("Offline")
            }
          }
      val profiles =
          object : UserProfileRepository {
            override suspend fun savePublicProfile(profile: UserProfile) = Unit

            override fun observeMembers(householdId: String) =
                if (membersAvailable)
                    flowOf(
                        listOf(UserProfile(owner, "Alex")) +
                            listOf(UserProfile(viewer, "Sam")).filter { asPeer })
                else flow { kotlinx.coroutines.awaitCancellation() }
          }
      val content: @Composable () -> Unit = {
        MaterialTheme {
          ReceiptsScreen(
              items,
              viewer,
              home,
              true,
              barcodeScanner = barcodeScanner,
              productCatalogRepository = catalog,
              expenseRepository = expenses,
              receiptCloudRepository = receiptCloud,
              profileRepository = profiles.takeIf { purchaseServices },
              expenseRecordings = recordings)
        }
      }
      if (restoration == null) compose.setContent(content) else restoration.setContent(content)
    }

    fun awaitHistory() {
      historyCard(id)
    }

    fun open() {
      awaitHistory()
      compose.onNodeWithTag("receipt_card_$id").performClick()
      compose.reviewFromDetailIfShown()
      compose.waitUntil(10_000) {
        compose.onAllNodesWithTag(ReceiptHistoryTestTags.TITLE).fetchSemanticsNodes().isNotEmpty()
      }
      compose.waitUntil(10_000) {
        compose
            .onAllNodes(hasTestTag(StagingTestTags.ADD) and isEnabled())
            .fetchSemanticsNodes()
            .isNotEmpty()
      }
    }

    fun backAndKeep(waitForHistory: Boolean = true) {
      compose.onNodeWithTag(StagingTestTags.BACK).performClick()
      compose.onNodeWithText("Keep changes").assertIsDisplayed()
      compose.onNodeWithTag("receipt_save_draft").performClick()
      if (waitForHistory) awaitHistory()
    }

    fun retained() = runBlocking { checkNotNull(store.loadById(owner, home, id)) }

    fun pendingCorrection() = runBlocking { checkNotNull(store.pendingCorrection(owner, home, id)) }

    fun details() = runBlocking { checkNotNull(store.details(owner, home, id)) }
  }

  private fun saveScreenshot(name: String, tag: String? = null) {
    val output = File(compose.activity.getExternalFilesDir(null), name)
    output.outputStream().use { stream ->
      (if (tag == null) compose.onRoot() else compose.onNodeWithTag(tag))
          .captureToImage()
          .asAndroidBitmap()
          .compress(Bitmap.CompressFormat.PNG, 100, stream)
    }
    InstrumentationRegistry.getInstrumentation()
        .uiAutomation
        .executeShellCommand("cp ${output.absolutePath} /sdcard/Download/$name")
        .close()
  }

  private object UnusedItems : ItemRepository {
    override suspend fun readItemFromServer(itemId: String): ItemServerRead = error("Not used")

    override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> =
        error("Server inventory reads are not used in this test")

    override fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>> = emptyFlow()

    override fun addItem(item: Item): ItemAdd = error("No inventory write expected")

    override fun addItems(submission: InventorySubmission): ItemWrite =
        error("No inventory write expected")

    override fun observeSubmission(
        submission: InventorySubmission
    ): Flow<InventorySubmissionStatus> = emptyFlow()

    override suspend fun updateItemImageIfAbsent(
        itemId: String,
        expectedName: String,
        image: ItemImage
    ): ItemImageUpdateResult = error("No image update expected")

    override fun updateItem(itemId: String, edit: ItemEdit): ItemWrite =
        error("No item update expected")

    override fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite =
        error("No status update expected")

    override fun deleteItemQueued(itemId: String): ItemWrite = error("No item delete expected")
  }
}
