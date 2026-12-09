// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.android.sharemate.R
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.staging.PurchasePreview
import com.android.sharemate.ui.staging.PurchaseReview
import com.android.sharemate.ui.staging.PurchaseReviewContent
import com.android.sharemate.ui.staging.PurchaseReviewError
import com.android.sharemate.ui.staging.ReceiptTotals
import com.android.sharemate.ui.staging.StagingScreen
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.ui.staging.StagingViewModel
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The redesigned sharing step, save feedback, photo strip and exit dialog of a receipt. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class ReceiptSharingDesignTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private val review =
      PurchaseReview(
          members = mapOf("a" to "Alex", "b" to "Blair"),
          paidBy = "a",
          participants = setOf("a", "b"))

  @Test
  fun sharingListsPayersAndSharesAndShowsAnErrorBanner() {
    var payer: String? = null
    compose.setContent {
      ShareMateTheme {
        PurchaseReviewContent(
            PurchasePreview(
                1000, mapOf("a" to 500L, "b" to 500L), PurchaseReviewError.NO_PARTICIPANTS),
            review,
            onPayer = { payer = it },
            onParticipant = {},
            enabled = true)
      }
    }
    compose.onNodeWithText("Shared subtotal: 10.00 CHF").assertExists()
    compose.onNodeWithTag(StagingTestTags.PAYER).assertTextContains("Alex").performClick()
    compose.onNodeWithTag(StagingTestTags.payer("a")).assertIsSelected()
    compose.onNodeWithTag(StagingTestTags.payer("b")).assertIsNotSelected().performClick()
    assertEquals("b", payer)
    compose.onNodeWithTag(StagingTestTags.share("b")).assertTextEquals("5.00 CHF")
    compose
        .onNodeWithTag(StagingTestTags.PURCHASE_ERROR)
        .assertTextEquals(compose.activity.getString(R.string.purchase_no_participants))
  }

  @Test
  fun sharingStepCallsTheUserYouAndEndsWithTheirCost() {
    val model =
        StagingViewModel(
            listOf(StagedItem("milk", "Milk", 1, 1000)),
            PurchaseReview.forUser("a", mapOf("a" to "Alex", "b" to "Blair"))
                .copy(participants = setOf("a", "b")))
    compose.setContent {
      ShareMateTheme {
        StagingScreen(
            model, onConfirm = {}, onBack = {}, onConfirmPurchase = {}, separateSharingStep = true)
      }
    }
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose.onNodeWithTag(StagingTestTags.PAYER).assertTextContains("You")
    compose.onNodeWithText("Alex").assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.share("b")).assertTextEquals("5.00 CHF")
    compose
        .onNodeWithTag(StagingTestTags.RECEIPT_TOTAL)
        .performScrollTo()
        .assertTextEquals("Receipt total", "10.00 CHF", includeEditableText = false)
    compose
        .onNodeWithTag(StagingTestTags.YOUR_COST)
        .performScrollTo()
        .assertTextEquals("Your cost", "5.00 CHF", includeEditableText = false)
    // "Confirm purchase" is pinned under the page, so it shows without scrolling.
    compose
        .onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE)
        .assertIsDisplayed()
        .assertTextEquals("Confirm purchase")
  }

  @Test
  fun sharingStepShowsEachMembersPhotoOrAPlaceholder() {
    val model =
        StagingViewModel(
            listOf(StagedItem("milk", "Milk", 1, 1000)),
            PurchaseReview.forUser("a", mapOf("a" to "Alex", "b" to "Blair")))
    compose.setContent {
      ShareMateTheme {
        StagingScreen(
            model,
            onConfirm = {},
            onBack = {},
            onConfirmPurchase = {},
            separateSharingStep = true,
            memberPhotos = mapOf("b" to "https://example.org/blair.png"))
      }
    }
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose.onNodeWithTag(StagingTestTags.avatar("b")).assertExists()
    compose.onNodeWithTag(StagingTestTags.avatar("a")).assertDoesNotExist()
    compose.onNodeWithTag(StagingTestTags.avatarPlaceholder("a")).assertExists()
  }

  @Test
  fun saveFeedbackStaysVisibleAboveConfirmPurchaseOnALongMemberList() {
    val members = (1..30).associate { "m$it" to "Member $it" }
    val model =
        StagingViewModel(
            listOf(StagedItem("milk", "Milk", 1, 3000)),
            PurchaseReview.forUser("m1", members).copy(participants = members.keys))
    compose.setContent {
      ShareMateTheme {
        StagingScreen(
            model,
            onConfirm = {},
            onBack = {},
            onConfirmPurchase = {},
            separateSharingStep = true,
            statusContent = {
              InventorySaveFeedback(InventorySaveState(InventorySavePhase.FAILED), true) {}
            })
      }
    }
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    // Shown without scrolling, right above the pinned button, outside the scrolling page.
    val status = compose.onNodeWithTag(InventorySaveTestTags.STATUS).assertIsDisplayed()
    val button = compose.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE).assertIsDisplayed()
    assertTrue(status.getUnclippedBoundsInRoot().bottom <= button.getUnclippedBoundsInRoot().top)
    compose.onNodeWithTag(StagingTestTags.share("m30")).assertIsNotDisplayed()
  }

  @Test
  fun aTallSaveFeedbackIsCappedSoConfirmPurchaseAndTheHeaderStayOnScreen() {
    val members = (1..30).associate { "m$it" to "Member $it" }
    val model =
        StagingViewModel(
            listOf(StagedItem("milk", "Milk", 1, 3000)),
            PurchaseReview.forUser("m1", members).copy(participants = members.keys))
    compose.setContent {
      ShareMateTheme {
        StagingScreen(
            model,
            onConfirm = {},
            onBack = {},
            onConfirmPurchase = {},
            separateSharingStep = true,
            statusContent = { Box(Modifier.fillMaxWidth().height(600.dp).testTag(TALL_STATUS)) })
      }
    }
    compose.onNodeWithTag(StagingTestTags.CONFIRM).performClick()
    compose.onNodeWithTag(StagingTestTags.CONFIRM_PURCHASE).assertIsDisplayed()
    compose.onNodeWithTag(StagingTestTags.BACK).assertIsDisplayed()
    // Only the top of the 600dp feedback shows; the rest scrolls inside the capped area.
    val shown = compose.onNodeWithTag(TALL_STATUS).getBoundsInRoot()
    assertTrue(shown.bottom - shown.top <= 160.dp)
  }

  @Test
  fun yourCostIsZeroWhenTheUserDoesNotShareAndHiddenWithoutAValidTotal() {
    val preview = mutableStateOf(PurchasePreview(1000, mapOf("b" to 1000L)))
    compose.setContent {
      ShareMateTheme {
        PurchaseReviewContent(
            preview.value,
            review.copy(currentUserId = "a", participants = setOf("b")),
            onPayer = {},
            onParticipant = {},
            enabled = true,
            totals = ReceiptTotals(1000, 1000, 0))
      }
    }
    compose
        .onNodeWithTag(StagingTestTags.YOUR_COST)
        .assertTextEquals("Your cost", "0.00 CHF", includeEditableText = false)

    compose.runOnIdle {
      preview.value =
          PurchasePreview(1000, mapOf("b" to 1000L), PurchaseReviewError.NO_PARTICIPANTS)
    }
    compose.onNodeWithTag(StagingTestTags.YOUR_COST).assertDoesNotExist()

    compose.runOnIdle {
      preview.value = PurchasePreview(null, error = PurchaseReviewError.MISSING_PRICE)
    }
    compose.onNodeWithTag(StagingTestTags.YOUR_COST).assertDoesNotExist()
  }

  @Test
  fun yourCostIsHiddenWhenTheTotalIsUnknownWithoutAnError() {
    compose.setContent {
      ShareMateTheme {
        PurchaseReviewContent(
            PurchasePreview(null),
            review.copy(currentUserId = "a"),
            onPayer = {},
            onParticipant = {},
            enabled = true,
            totals = ReceiptTotals(1000, 1000, 0))
      }
    }
    compose.onNodeWithTag(StagingTestTags.YOUR_COST).assertDoesNotExist()
  }

  @Test
  fun photoStripOpensThePhotoAndIsHiddenWithoutOne() {
    var expanded: String? = null
    compose.setContent {
      ShareMateTheme {
        ReceiptPhotoButton("content://receipt.jpg") { expanded = it }
        ReceiptPhotoButton(" ") { expanded = "blank" }
      }
    }
    compose.onNodeWithText("View receipt").assertExists()
    compose.onNodeWithText("Tap to expand the photo").assertExists()
    compose.onNodeWithTag(ReceiptHistoryTestTags.VIEW_PHOTO).performClick()
    assertEquals("content://receipt.jpg", expanded)
  }

  @Test
  fun exitDialogShowsItsFailureAsABanner() {
    compose.setContent {
      ShareMateTheme {
        ReceiptExitDialog(
            busy = false, failed = true, onSaveDraft = {}, onDiscard = {}, onDismiss = {})
      }
    }
    compose
        .onNodeWithTag(ReceiptDashboardTestTags.EXIT_ERROR)
        .assertTextEquals(compose.activity.getString(R.string.receipt_exit_failed))
  }

  private companion object {
    const val TALL_STATUS = "tall_status"
  }
}
