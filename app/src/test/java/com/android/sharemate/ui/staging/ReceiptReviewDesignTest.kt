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
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.receipts.ReceiptProgress
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The redesigned pieces of the receipt review: steps, item rows, cost switch and banners. */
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
  fun compactRowsShowThePriceOrANoPriceTagAndMissingPricesIsABanner() {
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
            hasText("3.50 CHF") and hasAnyAncestor(hasTestTag(StagingTestTags.item("milk"))),
            useUnmergedTree = true)
        .assertExists()
    compose
        .onNodeWithTag(StagingTestTags.LIST)
        .performScrollToNode(hasTestTag(StagingTestTags.item("bread")))
    compose
        .onNode(
            hasText("No price") and hasAnyAncestor(hasTestTag(StagingTestTags.item("bread"))),
            useUnmergedTree = true)
        .assertExists()
    compose.onNodeWithTag(StagingTestTags.costSharing("milk")).assertIsOn()
    compose.onNodeWithTag(StagingTestTags.MISSING_PRICES).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose
        .onNodeWithTag(StagingTestTags.MISSING_PRICES)
        .assertTextEquals("Not all items have a price. Correct them to continue.")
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
}
