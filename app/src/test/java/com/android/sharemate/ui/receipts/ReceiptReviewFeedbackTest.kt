// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.android.sharemate.R
import com.android.sharemate.ui.components.AppBannerTone
import com.android.sharemate.ui.theme.ShareMateTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The feedback of a retained receipt under review: the tone of every save message, the sync banner
 * and its Retry rule, the review notices and the barcode error.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class ReceiptReviewFeedbackTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private fun string(id: Int) = compose.activity.getString(id)

  @Test
  fun everySaveMessageGetsTheToneOfItsOutcome() {
    val tones =
        mapOf(
            R.string.purchase_save_success to AppBannerTone.INFO,
            R.string.inventory_save_success to AppBannerTone.INFO,
            R.string.inventory_save_loading to AppBannerTone.INFO,
            R.string.inventory_save_submitting to AppBannerTone.INFO,
            R.string.receipt_sync_saving to AppBannerTone.INFO,
            R.string.purchase_save_rejected to AppBannerTone.ERROR,
            R.string.inventory_save_failed to AppBannerTone.ERROR,
            R.string.inventory_save_recovery_failed to AppBannerTone.ERROR,
            R.string.receipt_save_changes_failed to AppBannerTone.ERROR,
            R.string.purchase_save_pending to AppBannerTone.WARNING,
            R.string.purchase_save_unknown to AppBannerTone.WARNING,
            R.string.inventory_save_pending to AppBannerTone.WARNING,
            R.string.inventory_save_shared_only to AppBannerTone.WARNING,
            R.string.receipt_sync_pending to AppBannerTone.WARNING)
    tones.forEach { (message, tone) ->
      assertEquals(
          compose.activity.resources.getResourceEntryName(message), tone, saveFeedbackTone(message))
    }
  }

  @Test
  fun syncFeedbackHidesRetryOnlyWhileTheReceiptLoadsOrSaves() {
    val phase = mutableStateOf(InventorySavePhase.LOADING)
    val editFailed = mutableStateOf(false)
    var retries = 0
    compose.setContent {
      ShareMateTheme {
        Column { ReceiptSyncFeedback(null, phase.value, editFailed.value) { retries++ } }
      }
    }
    val cases =
        listOf(
            InventorySavePhase.LOADING to R.string.receipt_sync_saving,
            InventorySavePhase.SUBMITTING to R.string.receipt_sync_saving,
            InventorySavePhase.PENDING to R.string.receipt_sync_pending,
            InventorySavePhase.FAILED to R.string.receipt_save_changes_failed,
            InventorySavePhase.RECOVERY_FAILED to R.string.receipt_save_changes_failed)
    cases.forEach { (current, message) ->
      compose.runOnIdle { phase.value = current }
      compose.onNodeWithTag(InventorySaveTestTags.STATUS).assertTextEquals(string(message))
      val saving = current == InventorySavePhase.LOADING || current == InventorySavePhase.SUBMITTING
      if (saving) compose.onNodeWithTag(InventorySaveTestTags.RETRY).assertDoesNotExist()
      else compose.onNodeWithTag(InventorySaveTestTags.RETRY).assertIsDisplayed().performClick()
    }
    compose.runOnIdle { assertEquals(3, retries) }

    // A confirmed receipt shows nothing, unless its last change could not be saved.
    compose.runOnIdle { phase.value = InventorySavePhase.CONFIRMED }
    compose.onNodeWithTag(InventorySaveTestTags.STATUS).assertDoesNotExist()
    compose.onNodeWithTag(InventorySaveTestTags.RETRY).assertDoesNotExist()
    compose.runOnIdle { editFailed.value = true }
    compose
        .onNodeWithTag(InventorySaveTestTags.STATUS)
        .assertTextEquals(string(R.string.receipt_save_changes_failed))
    compose.onNodeWithTag(InventorySaveTestTags.RETRY).assertIsDisplayed()
  }

  @Test
  fun syncFeedbackPrefersThePurchaseStateOverTheReceiptPhase() {
    compose.setContent {
      ShareMateTheme {
        Column {
          ReceiptSyncFeedback(
              InventorySaveState(InventorySavePhase.SUBMITTING),
              InventorySavePhase.FAILED,
              editFailed = false) {}
        }
      }
    }
    compose
        .onNodeWithTag(InventorySaveTestTags.STATUS)
        .assertTextEquals(string(R.string.receipt_sync_saving))
    compose.onNodeWithTag(InventorySaveTestTags.RETRY).assertDoesNotExist()
  }

  @Test
  fun reviewNoticesShowEachBannerWithItsOwnTag() {
    val notice = mutableStateOf<Int?>(null)
    val ownerOnly = mutableStateOf(false)
    val saved = mutableStateOf(false)
    compose.setContent {
      ShareMateTheme { Column { ReceiptReviewNotices(notice.value, ownerOnly.value, saved.value) } }
    }
    listOf(
            ReceiptHistoryTestTags.NOTICE,
            ReceiptHistoryTestTags.OWNER_ONLY,
            ReceiptHistoryTestTags.SAVED)
        .forEach { compose.onNodeWithTag(it).assertDoesNotExist() }

    compose.runOnIdle {
      notice.value = R.string.receipt_reopen_changed
      ownerOnly.value = true
      saved.value = true
    }
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.NOTICE)
        .assertTextEquals(string(R.string.receipt_reopen_changed))
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.OWNER_ONLY)
        .assertTextEquals(string(R.string.receipt_only_owner_restore_charge))
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.SAVED)
        .assertTextEquals(string(R.string.receipt_status_saved))

    compose.runOnIdle { notice.value = R.string.receipt_restored_edits_discarded }
    compose
        .onNodeWithTag(ReceiptHistoryTestTags.NOTICE)
        .assertTextEquals(string(R.string.receipt_restored_edits_discarded))
  }

  @Test
  fun barcodeErrorExplainsEachFailureAndIsHiddenWithoutOne() {
    val error = mutableStateOf<PurchaseBarcodeError?>(null)
    compose.setContent { ShareMateTheme { Column { BarcodeErrorText(error.value) } } }
    compose.onNodeWithTag(PurchaseBarcodeTestTags.ERROR).assertDoesNotExist()
    val messages =
        mapOf(
            PurchaseBarcodeError.UNREADABLE to R.string.barcode_lookup_unreadable,
            PurchaseBarcodeError.NOT_FOUND to R.string.barcode_lookup_not_found,
            PurchaseBarcodeError.NO_DETAILS to R.string.barcode_lookup_no_details,
            PurchaseBarcodeError.LOOKUP_FAILED to R.string.barcode_lookup_failed)
    messages.forEach { (current, message) ->
      compose.runOnIdle { error.value = current }
      compose.onNodeWithTag(PurchaseBarcodeTestTags.ERROR).assertTextEquals(string(message))
    }
  }
}
