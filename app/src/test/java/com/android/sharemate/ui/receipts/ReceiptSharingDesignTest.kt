// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.android.sharemate.R
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.staging.PurchasePreview
import com.android.sharemate.ui.staging.PurchaseReview
import com.android.sharemate.ui.staging.PurchaseReviewContent
import com.android.sharemate.ui.staging.PurchaseReviewError
import com.android.sharemate.ui.staging.StagingScreen
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.ui.staging.StagingViewModel
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Assert.assertEquals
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
  fun saveMessagesGetTheToneOfTheirOutcome() {
    assertEquals(AppBannerTone.INFO, saveFeedbackTone(R.string.purchase_save_success))
    assertEquals(AppBannerTone.INFO, saveFeedbackTone(R.string.receipt_sync_saving))
    assertEquals(AppBannerTone.ERROR, saveFeedbackTone(R.string.purchase_save_rejected))
    assertEquals(AppBannerTone.ERROR, saveFeedbackTone(R.string.receipt_save_changes_failed))
    assertEquals(AppBannerTone.WARNING, saveFeedbackTone(R.string.purchase_save_pending))
    assertEquals(AppBannerTone.WARNING, saveFeedbackTone(R.string.inventory_save_shared_only))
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
}
