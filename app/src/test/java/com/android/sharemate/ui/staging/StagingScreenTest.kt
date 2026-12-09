// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.staging

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.android.sharemate.R
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.receipts.PurchaseBarcodeTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StagingScreenTest {
  @Test
  fun receiptDeletionRequiresConfirmationAndCancelDoesNothing() {
    var deleted = 0
    composeTestRule.setContent {
      MaterialTheme {
        StagingContent(
            StagingUiState(),
            {},
            {},
            {},
            {},
            savedReceipt = SavedReceiptState(onDeleteReceipt = { deleted++ }))
      }
    }
    composeTestRule.onNodeWithTag(StagingTestTags.RECEIPT_MORE).performClick()
    composeTestRule.onNodeWithTag(StagingTestTags.RECEIPT_DELETE).performClick()
    composeTestRule
        .onNode(hasText("Are you sure you want to delete this receipt?"))
        .assertIsDisplayed()
    composeTestRule.onNode(hasText("Cancel")).performClick()
    assertEquals(0, deleted)
    composeTestRule.onNodeWithTag(StagingTestTags.RECEIPT_MORE).performClick()
    composeTestRule.onNodeWithTag(StagingTestTags.RECEIPT_DELETE).performClick()
    composeTestRule.onNode(hasText("Delete", substring = false)).performClick()
    assertEquals(1, deleted)
  }

  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  private val milk = StagedItem("milk", "Milk", quantity = 2, priceCents = 189)
  private val bread = StagedItem("bread", "Bread")

  private var confirmed: List<StagedItem>? = null
  private var backs = 0

  @Test
  fun privateReviewConfirmsDirectlyEvenWithSeparateSharingEnabled() {
    val model = StagingViewModel(listOf(milk))
    composeTestRule.setContent {
      MaterialTheme {
        StagingScreen(
            model,
            onConfirm = { confirmed = it },
            onBack = {},
            separateSharingStep = true,
            onConfirmPurchase = { error("Private review must not submit an expense") })
      }
    }
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    assertEquals(listOf(milk), confirmed)
  }

  @Test
  fun thePageScrollsAsAWholeWhileContinueStaysPinned() {
    val rows = mutableStateOf(listOf(milk))
    composeTestRule.setContent {
      MaterialTheme {
        StagingContent(
            state =
                StagingUiState(
                    items = rows.value,
                    purchase = PurchaseReview.forUser("a", mapOf("a" to "Alex"))),
            onItemClick = {},
            onDeleteItem = {},
            onConfirm = {},
            onBack = {},
            onAddItem = {},
            continueToSharing = true,
            previewContent = { Text("Receipt title", Modifier.testTag("title")) })
      }
    }
    fun continueBounds() =
        composeTestRule
            .onNodeWithTag(StagingTestTags.CONFIRM)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
    val short = continueBounds()
    composeTestRule.runOnIdle { rows.value = (0 until 50).map { milk.copy(id = "milk-$it") } }
    assertEquals(short, continueBounds())
    // The title, the items and the totals scroll together, under a pinned Continue.
    composeTestRule
        .onNodeWithTag(StagingTestTags.item("milk-40"))
        .performScrollTo()
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag("title").assertIsNotDisplayed()
    composeTestRule
        .onNodeWithTag(StagingTestTags.RECEIPT_TOTAL)
        .performScrollTo()
        .assertIsDisplayed()
    assertEquals(short, continueBounds())
  }

  @Test
  @Config(qualifiers = "w320dp-h640dp")
  fun compactReceiptWithPhotoAndBarcodeControlsKeepsItemsReachable() {
    assertCompactReceiptReachable(320.dp, 582.dp)
  }

  @Test
  @Config(qualifiers = "w640dp-h320dp-land")
  fun landscapeReceiptWithPhotoAndBarcodeControlsKeepsItemsReachable() {
    assertCompactReceiptReachable(640.dp, 262.dp)
  }

  private fun assertCompactReceiptReachable(width: Dp, height: Dp) {
    var selected: String? = null
    var scans = 0
    var additions = 0
    var continuations = 0
    composeTestRule.setContent {
      MaterialTheme {
        // Match the CI display's available area after its status and navigation bars.
        Box(Modifier.width(width).height(height)) {
          StagingContent(
              state =
                  StagingUiState(
                      items = listOf(milk, bread),
                      purchase = PurchaseReview.forUser("a", mapOf("a" to "Alex"))),
              onItemClick = { selected = it },
              onDeleteItem = {},
              onConfirm = { continuations++ },
              onBack = {},
              onAddItem = { additions++ },
              continueToSharing = true,
              previewContent = {
                Text("Receipt title", Modifier.height(68.dp))
                Box(Modifier.fillMaxWidth().height(160.dp))
              },
              itemActions = {
                Button(
                    onClick = { scans++ },
                    modifier = Modifier.testTag(PurchaseBarcodeTestTags.ADD)) {
                      Text("Barcode Scanner")
                    }
              })
        }
      }
    }
    composeTestRule
        .onNodeWithTag(StagingTestTags.item("bread"))
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    assertEquals("bread", selected)
    composeTestRule
        .onNodeWithTag(StagingTestTags.ADD)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    composeTestRule
        .onNodeWithTag(PurchaseBarcodeTestTags.ADD)
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    // Bread has no price yet: Continue is pinned and visible, but waits for it.
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).assertIsDisplayed().assertIsNotEnabled()
    composeTestRule
        .onNodeWithTag(StagingTestTags.MISSING_PRICES)
        .performScrollTo()
        .assertIsDisplayed()
    assertEquals(1, additions)
    assertEquals(1, scans)
    assertEquals(0, continuations)
  }

  @Test
  fun compactReviewRowsOpenTheirOwnDraftAndAddItemOpensANewOne() {
    val vm =
        StagingViewModel(listOf(milk, bread), PurchaseReview.forUser("a", mapOf("a" to "Alex")))
    composeTestRule.setContent {
      MaterialTheme {
        StagingContent(
            state = vm.state.collectAsState().value,
            onItemClick = vm::startEditing,
            onDeleteItem = vm::deleteItem,
            onConfirm = {},
            onBack = {},
            onAddItem = vm::startAdding,
            continueToSharing = true)
      }
    }
    composeTestRule
        .onNode(
            hasText(
                composeTestRule.activity.getString(R.string.staging_quantity, milk.quantity),
                substring = true) and hasAnyAncestor(hasTestTag(StagingTestTags.item("milk"))),
            useUnmergedTree = true)
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag(StagingTestTags.item("milk")).performClick()
    composeTestRule.runOnIdle {
      assertEquals("milk", vm.state.value.draft?.itemId)
      vm.cancelEditing()
    }
    composeTestRule.onNodeWithTag(StagingTestTags.item("bread")).performScrollTo().performClick()
    composeTestRule.runOnIdle {
      assertEquals("bread", vm.state.value.draft?.itemId)
      vm.cancelEditing()
    }
    composeTestRule.onNodeWithTag(StagingTestTags.ADD).performScrollTo().performClick()
    composeTestRule.runOnIdle {
      assertNull(vm.state.value.draft?.itemId)
      assertEquals("", vm.state.value.draft?.name)
    }
  }

  @Test
  fun confirmedReceiptShowsItsShareWithoutAnotherSave() {
    val vm =
        StagingViewModel(
            listOf(milk),
            PurchaseReview.forUser("a", mapOf("a" to "Alex", "b" to "Blair"))
                .copy(paidBy = "b", participants = setOf("a")))
    composeTestRule.setContent {
      MaterialTheme {
        StagingScreen(
            vm,
            onConfirm = {},
            onBack = {},
            actionsEnabled = false,
            separateSharingStep = true,
            savedReceipt = SavedReceiptState(savedPurchase = true))
      }
    }
    composeTestRule.onNodeWithTag(StagingTestTags.ADD).assertDoesNotExist()
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    composeTestRule
        .onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(3f, 0f..3f, 2)))
        .assertIsDisplayed()
    composeTestRule.onNodeWithTag("staging_share_a").assertIsDisplayed()
    composeTestRule.onNodeWithTag(StagingTestTags.PAYER).assertIsNotEnabled()
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE).assertDoesNotExist()
  }

  @Test
  fun blockedReceiptHidesSharingControlsAndDisablesSaveForAValidSplit() {
    val review =
        PurchaseReview.forUser("a", mapOf("a" to "Alex", "b" to "Blair"))
            .copy(participants = setOf("a", "b"))
    val vm = StagingViewModel(listOf(milk), review)
    val sharingBlocked = mutableStateOf(false)
    composeTestRule.setContent {
      MaterialTheme {
        StagingScreen(
            vm,
            onConfirm = {},
            onBack = {},
            onConfirmPurchase = { error("Blocked sharing must not submit a purchase") },
            separateSharingStep = true,
            savedReceipt = SavedReceiptState(sharingBlocked = sharingBlocked.value))
      }
    }
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    // "Paid by" is one dropdown field; its member options only exist while it is open.
    val payers = listOf(composeTestRule.onNodeWithTag(StagingTestTags.PAYER))
    val participants =
        review.members.keys.map { composeTestRule.onNodeWithTag(StagingTestTags.participant(it)) }
    val save = composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE)
    (payers + participants).forEach { it.assertExists() }
    save.assertIsEnabled()

    composeTestRule.runOnIdle { sharingBlocked.value = true }

    (payers + participants).forEach { it.assertDoesNotExist() }
    save.assertIsNotEnabled()
  }

  @Test
  fun bothPurchaseLayoutsShareConfirmationGuards() {
    val separate = mutableStateOf(false)
    val enabled = mutableStateOf(true)
    val hasCallback = mutableStateOf(true)
    val vm = StagingViewModel(listOf(milk), PurchaseReview.forUser("a", mapOf("a" to "Alex")))
    var submissions = 0
    composeTestRule.setContent {
      MaterialTheme {
        StagingScreen(
            vm,
            {},
            {},
            actionsEnabled = enabled.value,
            onConfirmPurchase =
                if (hasCallback.value) {
                  { submissions++ }
                } else null,
            separateSharingStep = separate.value)
      }
    }
    for (separated in listOf(false, true)) {
      composeTestRule.runOnIdle { separate.value = separated }
      if (separated) composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
      val confirm = composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE)
      // Pinned under the sharing step, in the list otherwise.
      (if (separated) confirm else confirm.performScrollTo()).assertIsNotEnabled()
      composeTestRule.runOnIdle { vm.toggleParticipant("a") }
      confirm.assertIsEnabled().performClick()
      composeTestRule.runOnIdle { enabled.value = false }
      confirm.assertIsNotEnabled()
      composeTestRule.runOnIdle {
        enabled.value = true
        hasCallback.value = false
      }
      confirm.assertIsNotEnabled()
      composeTestRule.runOnIdle {
        hasCallback.value = true
        vm.toggleParticipant("a")
      }
    }
    assertEquals(2, submissions)
  }

  @Test
  fun separateSharingStepDoesNotSubmitOnContinueAndReturnsToItems() {
    val vm = StagingViewModel(listOf(milk), PurchaseReview.forUser("a", mapOf("a" to "Alex")))
    var purchase: ReviewedPurchase? = null
    composeTestRule.setContent {
      MaterialTheme {
        StagingScreen(
            vm,
            onConfirm = { confirmed = it },
            onBack = { backs++ },
            onConfirmPurchase = { purchase = it },
            separateSharingStep = true)
      }
    }
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE).assertIsNotEnabled()
    assertNull(confirmed)
    assertNull(purchase)
    composeTestRule.onNodeWithTag(StagingTestTags.BACK).performClick()
    composeTestRule.onNodeWithTag(StagingTestTags.ADD).assertIsDisplayed()
    assertEquals(0, backs)
  }

  private fun setScreen(viewModel: StagingViewModel) {
    composeTestRule.setContent {
      MaterialTheme {
        StagingScreen(viewModel, onConfirm = { confirmed = it }, onBack = { backs++ })
      }
    }
  }

  private fun assertRowShows(id: String, text: String) {
    composeTestRule
        .onNode(
            hasText(text) and hasAnyAncestor(hasTestTag(StagingTestTags.item(id))),
            useUnmergedTree = true)
        .assertIsDisplayed()
  }

  @Test
  fun purchaseModeLabelsPinnedButtonAndSavesOnlyInventory() {
    val review = PurchaseReview.forUser("a", mapOf("a" to "Alex", "b" to "Blair"))
    val vm = StagingViewModel(listOf(milk), review)
    vm.selectPayer("b")
    vm.toggleParticipant("a")
    var purchase: ReviewedPurchase? = null
    composeTestRule.setContent {
      MaterialTheme {
        StagingScreen(
            vm, onConfirm = { confirmed = it }, onBack = {}, onConfirmPurchase = { purchase = it })
      }
    }
    val context = ApplicationProvider.getApplicationContext<Context>()
    composeTestRule
        .onNodeWithTag(StagingTestTags.CONFIRM)
        .assertTextEquals(context.getString(R.string.purchase_save_inventory_only))
        .assertIsEnabled()
        .performClick()
    assertEquals(listOf(milk), confirmed)
    assertNull(purchase)
  }

  @Test
  fun inventoryModeKeepsConfirmLabel() {
    setScreen(StagingViewModel(listOf(milk)))
    val context = ApplicationProvider.getApplicationContext<Context>()
    composeTestRule
        .onNodeWithTag(StagingTestTags.CONFIRM)
        .assertTextEquals(context.getString(R.string.staging_confirm))
  }

  @Test
  fun anotherHouseholdMemberCanPayIndependentlyOfParticipants() {
    val vm =
        StagingViewModel(
            listOf(milk), PurchaseReview.forUser("a", mapOf("a" to "Alex", "b" to "Blair")))
    vm.toggleParticipant("b")
    var purchase: ReviewedPurchase? = null
    composeTestRule.setContent {
      MaterialTheme {
        StagingScreen(vm, onConfirm = {}, onBack = {}, onConfirmPurchase = { purchase = it })
      }
    }
    choosePayer("b")
    composeTestRule
        .onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE)
        .performScrollTo()
        .assertIsEnabled()
        .performClick()
    assertEquals("b", purchase?.paidBy)
    choosePayer("a")
    composeTestRule
        .onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE)
        .performScrollTo()
        .assertIsEnabled()
        .performClick()
    assertEquals("a", purchase?.paidBy)
  }

  @Test
  fun listsEachItemWithItsNameQuantityAndPrice() {
    setScreen(StagingViewModel(listOf(milk, bread)))

    assertRowShows("milk", "Milk")
    assertRowShows("milk", "Qty 2")
    assertRowShows("milk", "1.89 CHF")
    assertRowShows("bread", "Bread")
    assertRowShows("bread", "Qty 1")
    assertRowShows("bread", "No price")
    composeTestRule.onNodeWithTag(StagingTestTags.EMPTY).assertDoesNotExist()
  }

  @Test
  fun emptyListShowsEmptyStateAndDisablesConfirm() {
    setScreen(StagingViewModel(emptyList()))

    composeTestRule.onNodeWithTag(StagingTestTags.EMPTY).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StagingTestTags.LIST).assertDoesNotExist()
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).assertIsNotEnabled().performClick()
    assertNull(confirmed)
  }

  @Test
  fun confirmHandsBackTheCurrentList() {
    val viewModel = StagingViewModel(listOf(milk, bread))
    setScreen(viewModel)
    viewModel.startEditing("bread")
    viewModel.updateDraftPrice("2")
    viewModel.saveDraft()

    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).assertIsEnabled().performClick()

    assertEquals(listOf(milk, bread.copy(priceCents = 200)), confirmed)
  }

  @Test
  fun missingScannedPriceShowsErrorAndBlocksContinue() {
    setScreen(StagingViewModel(listOf(milk, bread)))

    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).performClick()

    composeTestRule.onNodeWithTag(StagingTestTags.MISSING_PRICES).assertIsDisplayed()
    assertNull(confirmed)
  }

  @Test
  fun listFollowsTheViewModel() {
    val viewModel = StagingViewModel(listOf(milk, bread))
    setScreen(viewModel)

    viewModel.deleteItem("milk")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(StagingTestTags.item("milk")).assertDoesNotExist()
    composeTestRule.onNodeWithTag(StagingTestTags.item("bread")).assertIsDisplayed()

    viewModel.deleteItem("bread")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag(StagingTestTags.EMPTY).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).assertIsNotEnabled()
  }

  @Test
  fun confirmIsDisabledWhileAnItemIsBeingEdited() {
    // The edit dialog is covered by instrumented tests: text fields in dialogs never get idle
    // under Robolectric, so this test draws the stateless content with an open draft instead.
    var state by
        mutableStateOf(StagingUiState(listOf(milk), StagedItemDraft("milk", "Milk", "2", "1.89")))
    composeTestRule.setContent {
      MaterialTheme {
        StagingContent(state, onItemClick = {}, onDeleteItem = {}, onConfirm = {}, onBack = {})
      }
    }
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).assertIsNotEnabled()

    state = state.copy(draft = null)
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).assertIsEnabled()
  }

  @Test
  fun backArrowCallsOnBack() {
    setScreen(StagingViewModel(listOf(milk)))

    composeTestRule.onNodeWithTag(StagingTestTags.BACK).performClick()

    assertEquals(1, backs)
    assertNull(confirmed)
  }

  @Test
  fun tappingARowReportsItsId() {
    val clicked = mutableListOf<String>()
    composeTestRule.setContent {
      MaterialTheme {
        StagingContent(
            StagingUiState(listOf(milk, bread)),
            onItemClick = { clicked += it },
            onDeleteItem = {},
            onConfirm = {},
            onBack = {})
      }
    }

    composeTestRule.onNodeWithTag(StagingTestTags.item("bread")).performClick()
    composeTestRule.onNodeWithTag(StagingTestTags.item("milk")).performClick()

    assertEquals(listOf("bread", "milk"), clicked)
  }

  @Test
  fun deleteButtonRemovesOnlyThatItemWithoutEditingIt() {
    val viewModel = StagingViewModel(listOf(milk, bread))
    setScreen(viewModel)

    composeTestRule.onNodeWithTag(StagingTestTags.delete("milk")).performClick()

    composeTestRule.onNodeWithTag(StagingTestTags.item("milk")).assertDoesNotExist()
    assertRowShows("bread", "Bread")
    assertEquals(listOf(bread), viewModel.state.value.items)
    assertNull(viewModel.state.value.draft)
  }

  @Test
  fun swipingARowToTheLeftDeletesIt() {
    val viewModel = StagingViewModel(listOf(milk, bread))
    setScreen(viewModel)

    composeTestRule.onNodeWithTag(StagingTestTags.item("bread")).performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag(StagingTestTags.item("bread")).assertDoesNotExist()
    assertEquals(listOf(milk), viewModel.state.value.items)
  }

  @Test
  fun swipingARowToTheRightKeepsIt() {
    val viewModel = StagingViewModel(listOf(milk))
    setScreen(viewModel)

    composeTestRule.onNodeWithTag(StagingTestTags.item("milk")).performTouchInput { swipeRight() }
    composeTestRule.waitForIdle()

    assertRowShows("milk", "Milk")
    assertEquals(listOf(milk), viewModel.state.value.items)
  }

  @Test
  fun deletingTheLastItemShowsEmptyStateAndDisablesConfirm() {
    setScreen(StagingViewModel(listOf(milk)))

    composeTestRule.onNodeWithTag(StagingTestTags.delete("milk")).performClick()

    composeTestRule.onNodeWithTag(StagingTestTags.EMPTY).assertIsDisplayed()
    composeTestRule.onNodeWithTag(StagingTestTags.CONFIRM).assertIsNotEnabled()
  }

  /** Opens the "Paid by" dropdown and picks [uid]. */
  private fun choosePayer(uid: String) {
    composeTestRule.onNodeWithTag(StagingTestTags.PAYER).performScrollTo().performClick()
    composeTestRule.onNodeWithTag(StagingTestTags.payer(uid)).performClick()
  }
}
