// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import com.android.sharemate.R
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.image.TemporaryPhotoStore
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.receipt.AndroidReceiptPhotoStore
import com.android.sharemate.model.receipt.ReceiptReader
import com.android.sharemate.model.staging.AndroidInventorySubmissionStore
import com.android.sharemate.ui.photo.PhotoPage
import com.android.sharemate.ui.photo.PhotoPickerState
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.photo.PhotoSource
import com.android.sharemate.ui.photo.SelectedPhoto
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.ui.theme.ShareMateTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The "Unreadable photo" screen, shown when a receipt scan finds no items. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS-w411dp-h891dp")
class ReceiptUnreadablePhotoTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private fun string(id: Int) = compose.activity.getString(id)

  @Test
  fun explainsTheFailureAndOffersThreeWaysOn() {
    val calls = mutableListOf<String>()
    compose.setContent {
      ShareMateTheme {
        ReceiptUnreadableContent(
            photoUri = null,
            busy = false,
            onBack = { calls += "back" },
            onRetake = { calls += "retake" },
            onChooseAnother = { calls += "gallery" },
            onAddByHand = { calls += "manual" })
      }
    }

    compose.onNodeWithText(string(R.string.receipt_unreadable_title)).assertIsDisplayed()
    compose.onNodeWithText(string(R.string.receipt_unreadable_hint)).assertIsDisplayed()
    compose.onNodeWithTag(ReceiptUnreadableTestTags.PHOTO).assertExists()
    compose.onNodeWithTag(ReceiptUnreadableTestTags.RETAKE).performScrollTo().performClick()
    compose.onNodeWithTag(ReceiptUnreadableTestTags.GALLERY).performScrollTo().performClick()
    compose.onNodeWithTag(ReceiptUnreadableTestTags.MANUAL).performScrollTo().performClick()
    compose.onNodeWithTag(ReceiptDashboardTestTags.BACK).performClick()

    assertEquals(listOf("retake", "gallery", "manual", "back"), calls)
  }

  @Test
  fun whileBusyItShowsProgressAndIgnoresEveryAction() {
    var calls = 0
    compose.setContent {
      ShareMateTheme {
        ReceiptUnreadableContent(
            photoUri = null,
            busy = true,
            onBack = { calls++ },
            onRetake = { calls++ },
            onChooseAnother = { calls++ },
            onAddByHand = { calls++ })
      }
    }

    compose.onNodeWithTag(PhotoPickerTestTags.LOADING).assertExists()
    listOf(
            ReceiptUnreadableTestTags.RETAKE,
            ReceiptUnreadableTestTags.GALLERY,
            ReceiptUnreadableTestTags.MANUAL)
        .forEach { compose.onNodeWithTag(it).performScrollTo().assertIsNotEnabled() }
    compose.onNodeWithTag(ReceiptDashboardTestTags.BACK).performClick()

    assertEquals(0, calls)
  }

  @Test
  fun theScreenStaysWhileTheUserActsOnThePhotoUntilAnotherOneIsChosen() {
    val first = SelectedPhoto("file://first.png", PhotoSource.GALLERY)
    val failed =
        PhotoPickerState(
            selection = first, visible = true, failed = true, confirmationFailed = true)
    var state by mutableStateOf(PhotoPickerState(selection = first, visible = true))
    var unreadable = false
    compose.setContent { unreadable = rememberUnreadablePhoto(state) }

    compose.runOnIdle { assertFalse("A photo not read yet", unreadable) }
    compose.runOnIdle { state = failed }
    compose.runOnIdle { assertTrue("The scan found no items", unreadable) }
    // Adding the items by hand makes the picker busy and clears its failure.
    compose.runOnIdle {
      state = failed.copy(busy = true, failed = false, confirmationFailed = false)
    }
    compose.runOnIdle { assertTrue("Still the same photo", unreadable) }
    compose.runOnIdle { state = failed.copy(page = PhotoPage.CAMERA, confirmationFailed = false) }
    compose.runOnIdle { assertFalse("The camera is open", unreadable) }
    compose.runOnIdle {
      state =
          PhotoPickerState(
              selection = SelectedPhoto("file://second.png", PhotoSource.GALLERY), visible = true)
    }
    compose.runOnIdle { assertFalse("Another photo was chosen", unreadable) }
    compose.runOnIdle { state = failed.copy(visible = false) }
    compose.runOnIdle { assertFalse("The picker is closed", unreadable) }
  }

  @Test
  fun aScanWithoutItemsShowsTheScreenAndTheManualPathOpensAnEmptyReview() {
    val activity = compose.activity
    val context = activity.applicationContext
    val file = File.createTempFile("receipt-unreadable", ".png", activity.cacheDir)
    val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bitmap.recycle()
    val uri = Uri.fromFile(file).toString()
    val store =
        object : TemporaryPhotoStore {
          override suspend fun createCapture() = error("Unexpected camera call")

          override suspend fun importImage(uri: String) = Uri.fromFile(file).toString()

          override suspend fun validate(uri: String) = Unit

          override suspend fun delete(uri: String) = Unit
        }
    val photo = PhotoPickerViewModel(store, SavedStateHandle())
    val itemRepository = mock(ItemRepository::class.java)
    val historyStore = AndroidInventorySubmissionStore(context, Dispatchers.Main.immediate)
    val history =
        ReceiptHistoryViewModel(
            itemRepository,
            historyStore,
            AndroidReceiptPhotoStore(context, Dispatchers.Main.immediate),
            "owner",
            "home",
            expenses = mock(ExpenseSubmissionRepository::class.java),
            synchronization = ReceiptHistorySync(historyStore, EmptyReceiptCloud, "owner", "home"),
            now = { 0L })
    try {
      compose.setContent {
        ShareMateTheme {
          ReceiptHistoryFlow(
              photo,
              ReceiptReader { emptyList() },
              history,
              sharedHousehold = false,
              showBalances = false,
              onOpenBalances = {},
              onPurchase = null,
              itemRepository = itemRepository,
              expenseRepository = null,
              userId = "owner",
              householdId = "home",
              purchaseReview = null)
        }
      }
      compose.onNodeWithText(string(R.string.scan_receipt)).performClick()
      compose.onNodeWithTag(ReceiptScanSheetTestTags.SHEET).assertExists()
      compose.runOnIdle { photo.select(uri) }
      compose.waitUntil(WAIT_TIMEOUT_MS) {
        photo.state.value.selection != null && !photo.state.value.busy
      }
      compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
      compose.waitUntil(WAIT_TIMEOUT_MS) { !photo.state.value.busy }

      compose.onNodeWithTag(ReceiptUnreadableTestTags.SCREEN).assertExists()
      compose.onNodeWithTag(ReceiptUnreadableTestTags.MANUAL).performScrollTo().performClick()
      compose.waitUntil(WAIT_TIMEOUT_MS) { photo.state.value.confirmed }

      compose.onNodeWithText(string(R.string.staging_title)).assertIsDisplayed()
      compose.onNodeWithTag(StagingTestTags.EMPTY).assertExists()
      compose.onNodeWithTag(ReceiptUnreadableTestTags.SCREEN).assertDoesNotExist()
    } finally {
      file.delete()
    }
  }

  private companion object {
    const val WAIT_TIMEOUT_MS = 10_000L
  }
}
