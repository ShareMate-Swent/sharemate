// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.staging

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.receipts.ReceiptProgress
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The redesigned pieces of the receipt review: steps, item rows, cost switch, banners, subtotals,
 * add actions and the "Edit item" dialog.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class ReceiptReviewDesignTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val priced = StagedItem("milk", "Milk", 2, 350)
  private val unpriced = StagedItem("bread", "Bread", 1, null)

  @Test
  fun stepsAreNumberedAndReportTheirProgress() {
    var completed by mutableIntStateOf(1)
    compose.setContent { ShareMateTheme { ReceiptProgress(completed) } }
    compose.onNodeWithText("1. Photo").assertExists()
    compose.onNodeWithText("2. Review").assertExists()
    compose.onNodeWithText("3. Share").assertExists()
    compose.runOnIdle { completed = 3 }
    compose
        .onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.ProgressBarRangeInfo,
                androidx.compose.ui.semantics.ProgressBarRangeInfo(3f, 0f..3f, 2)))
        .assertExists()
  }

  @Test
  fun costSwitchSaysSharedOrPersonalAndIsASwitch() {
    var included by mutableStateOf(true)
    compose.setContent {
      ShareMateTheme {
        CostSharingToggle(included, { included = it }, enabled = true, itemName = "Milk")
      }
    }
    val toggle = compose.onNodeWithContentDescription("Share cost for Milk")
    toggle.assertIsOn().assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
    compose.onNodeWithText("Shared", useUnmergedTree = true).assertExists()
    toggle.performClick().assertIsOff()
    compose.onNodeWithText("Personal", useUnmergedTree = true).assertExists()
    compose.onNodeWithText("Shared", useUnmergedTree = true).assertDoesNotExist()
  }

  @Test
  fun compactRowsShowQuantityAndPriceAndAMissingPriceWarnsBeforeContinue() {
    compose.setContent {
      ShareMateTheme {
        StagingContent(
            state =
                StagingUiState(
                    items = listOf(priced, unpriced),
                    purchase = PurchaseReview.forUser("a", mapOf("a" to "Alex"))),
            onItemClick = {},
            onDeleteItem = {},
            onConfirm = {},
            onBack = {},
            continueToSharing = true,
            onCostSharingChange = { _, _ -> })
      }
    }
    compose
        .onNode(
            hasText("Qty 2 · 3.50 CHF") and
                hasAnyAncestor(hasTestTag(StagingTestTags.item("milk"))),
            useUnmergedTree = true)
        .assertExists()
    compose
        .onNode(
            hasText("No price") and hasAnyAncestor(hasTestTag(StagingTestTags.item("bread"))),
            useUnmergedTree = true)
        .assertExists()
    compose.onNodeWithTag(StagingTestTags.costSharing("milk")).assertIsOn()
    compose.onNodeWithTag(StagingTestTags.delete("milk")).assertDoesNotExist()
    // The warning shows before Continue is tapped, and Continue waits for the price.
    compose
        .onNodeWithTag(StagingTestTags.MISSING_PRICES)
        .assertTextEquals("Not all items have a price. Correct them to continue.")
    compose.onNodeWithTag(StagingTestTags.CONFIRM).assertIsNotEnabled()
    compose
        .onNodeWithTag(StagingTestTags.TOTAL)
        .assertTextEquals("Shared subtotal", "Unavailable", includeEditableText = false)
    compose
        .onNodeWithTag(StagingTestTags.PERSONAL_SUBTOTAL)
        .assertTextEquals("Personal subtotal", "0.00 CHF", includeEditableText = false)
    compose
        .onNodeWithTag(StagingTestTags.RECEIPT_TOTAL)
        .assertTextEquals("Receipt total", "Unavailable", includeEditableText = false)
  }

  @Test
  fun scanBarcodeSitsNextToAddItem() {
    var scans = 0
    var additions = 0
    compose.setContent {
      ShareMateTheme {
        StagingContent(
            state =
                StagingUiState(
                    items = listOf(priced),
                    purchase = PurchaseReview.forUser("a", mapOf("a" to "Alex"))),
            onItemClick = {},
            onDeleteItem = {},
            onConfirm = {},
            onBack = {},
            onAddItem = { additions++ },
            continueToSharing = true,
            onScanBarcode = { scans++ })
      }
    }
    val add = compose.onNodeWithTag(StagingTestTags.ADD).assertTextEquals("Add item")
    val scan =
        compose.onNodeWithTag(StagedItemEditTestTags.SCAN_BARCODE).assertTextEquals("Scan barcode")
    val addBounds = add.getUnclippedBoundsInRoot()
    val scanBounds = scan.getUnclippedBoundsInRoot()
    assertEquals(addBounds.top, scanBounds.top)
    assertTrue(addBounds.right <= scanBounds.left)
    add.performClick()
    scan.performClick()
    assertEquals(1, additions)
    assertEquals(1, scans)
  }

  @Test
  fun editItemDialogPutsQuantityNextToThePriceAndDeletesTheItem() {
    val model =
        StagingViewModel(
            listOf(priced, unpriced), PurchaseReview.forUser("a", mapOf("a" to "Alex")))
    compose.setContent {
      ShareMateTheme {
        StagingScreen(
            model, onConfirm = {}, onBack = {}, separateSharingStep = true, onScanBarcode = {})
      }
    }
    compose.onNodeWithTag(StagingTestTags.item("bread")).performScrollTo().performClick()
    compose.onNodeWithText("Edit item").assertExists()
    assertEquals(
        compose.onNodeWithTag(StagedItemEditTestTags.QUANTITY).getUnclippedBoundsInRoot().top,
        compose.onNodeWithTag(StagedItemEditTestTags.PRICE).getUnclippedBoundsInRoot().top)
    // The barcode scanner is next to "Add item", so the form does not repeat it.
    compose
        .onNode(
            hasTestTag(StagedItemEditTestTags.SCAN_BARCODE) and
                hasAnyAncestor(hasTestTag(StagedItemEditTestTags.DIALOG)))
        .assertDoesNotExist()
    compose
        .onNodeWithTag(StagedItemEditTestTags.DELETE)
        .assertTextEquals("Delete item")
        .performClick()
    compose.runOnIdle {
      assertEquals(listOf(priced), model.state.value.items)
      assertNull(model.state.value.draft)
    }
    compose.onNodeWithTag(StagedItemEditTestTags.DIALOG).assertDoesNotExist()
    // A new item has nothing to delete yet.
    compose.onNodeWithTag(StagingTestTags.ADD).performScrollTo().performClick()
    compose.onNodeWithTag(StagedItemEditTestTags.DIALOG).assertExists()
    compose.onNodeWithTag(StagedItemEditTestTags.DELETE).assertDoesNotExist()
  }

  @Test
  fun aRefusedCorrectionIsAnErrorBanner() {
    compose.setContent {
      ShareMateTheme {
        StagingContent(
            state = StagingUiState(items = listOf(priced)),
            onItemClick = {},
            onDeleteItem = {},
            onConfirm = {},
            onBack = {},
            savedReceipt = SavedReceiptState(confirmationError = "Could not save changes"))
      }
    }
    compose
        .onNodeWithTag(StagingTestTags.CONFIRMATION_ERROR)
        .assertTextEquals("Could not save changes")
  }

  @Test
  fun aRefusedCorrectionStaysVisibleAboveTheButtonOnALongReview() {
    val items = (1..30).map { StagedItem("item$it", "Item $it", 1, 100) }
    compose.setContent {
      ShareMateTheme {
        StagingContent(
            state = StagingUiState(items = items),
            onItemClick = {},
            onDeleteItem = {},
            onConfirm = {},
            onBack = {},
            compactReview = true,
            savedReceipt = SavedReceiptState(confirmationError = "Could not save changes"))
      }
    }
    // Shown without scrolling: pinned outside the scrolling page, right above the button.
    compose.onNodeWithTag(StagingTestTags.CONFIRMATION_ERROR).assertIsDisplayed()
    compose
        .onNode(
            hasTestTag(StagingTestTags.CONFIRMATION_ERROR) and
                hasAnyAncestor(hasTestTag(StagingTestTags.CONTENT)))
        .assertDoesNotExist()
    val banner =
        compose.onNodeWithTag(StagingTestTags.CONFIRMATION_ERROR).getUnclippedBoundsInRoot()
    val button = compose.onNodeWithTag(StagingTestTags.CONFIRM).getUnclippedBoundsInRoot()
    assertTrue(banner.bottom <= button.top)
  }
}
