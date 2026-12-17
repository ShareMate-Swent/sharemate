// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import com.android.sharemate.R
import com.android.sharemate.model.finance.ExpenseSubmissionRepository
import com.android.sharemate.model.image.MAX_INPUT_PHOTO_PIXELS
import com.android.sharemate.model.image.PhotoImportRejection
import com.android.sharemate.model.image.PhotoImportValidationException
import com.android.sharemate.model.image.TemporaryPhotoStore
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.receipt.AndroidReceiptPhotoStore
import com.android.sharemate.model.receipt.ReceiptItem
import com.android.sharemate.model.receipt.ReceiptPhotoStore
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
import java.io.IOException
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
    compose.setContent { unreadable = rememberUnreadablePhoto(state, saveFailed = false) }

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
  fun anErrorShowsAboveTheActions() {
    compose.setContent {
      ShareMateTheme {
        ReceiptUnreadableContent(
            photoUri = null,
            busy = false,
            error = "Photo too large",
            onBack = {},
            onRetake = {},
            onChooseAnother = {},
            onAddByHand = {})
      }
    }

    compose
        .onNodeWithTag(ReceiptUnreadableTestTags.ERROR)
        .performScrollTo()
        .assertIsDisplayed()
        .assert(hasText("Photo too large"))
  }

  @Test
  fun aPhotoThatCouldNotBeSavedIsNotCalledUnreadable() {
    val photo = SelectedPhoto("file://first.png", PhotoSource.GALLERY)
    val state =
        PhotoPickerState(
            selection = photo, visible = true, failed = true, confirmationFailed = true)
    var unreadable = true
    compose.setContent { unreadable = rememberUnreadablePhoto(state, saveFailed = true) }

    compose.runOnIdle { assertFalse(unreadable) }
  }

  /** The receipt history flow with a scan that reads [items] and a photo store that can fail. */
  private inner class ScanFlow(items: List<ReceiptItem>) {
    private val activity = compose.activity
    private val file = File.createTempFile("receipt-unreadable", ".png", activity.cacheDir)
    /** `File.toURI` is well formed on every OS, unlike `Uri.fromFile` under SDK 28. */
    val uri: String = file.toURI().toString()
    /** Whether keeping the receipt photo fails, so the draft cannot be saved. */
    var retainFails = false
    private val temporary =
        object : TemporaryPhotoStore {
          override suspend fun createCapture() = error("Unexpected camera call")

          override suspend fun importImage(uri: String): String =
              if (uri == TOO_LARGE)
                  throw PhotoImportValidationException(
                      PhotoImportRejection.PIXEL_LIMIT, "Too large")
              else this@ScanFlow.uri

          override suspend fun validate(uri: String) = Unit

          override suspend fun delete(uri: String) = Unit
        }
    val photo = PhotoPickerViewModel(temporary, SavedStateHandle())

    init {
      val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
      file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
      bitmap.recycle()
      val context = activity.applicationContext
      val photos = AndroidReceiptPhotoStore(context, Dispatchers.Main.immediate)
      val failingPhotos =
          object : ReceiptPhotoStore {
            override suspend fun retain(sourceUri: String, receiptId: String): String =
                if (retainFails) throw IOException("Disk full")
                else photos.retain(sourceUri, receiptId)

            override suspend fun delete(receiptId: String) = photos.delete(receiptId)
          }
      val itemRepository = mock(ItemRepository::class.java)
      val historyStore = AndroidInventorySubmissionStore(context, Dispatchers.Main.immediate)
      val history =
          ReceiptHistoryViewModel(
              itemRepository,
              historyStore,
              failingPhotos,
              "owner",
              "home",
              expenses = mock(ExpenseSubmissionRepository::class.java),
              synchronization =
                  ReceiptHistorySync(historyStore, EmptyReceiptCloud, "owner", "home"),
              now = { 0L })
      compose.setContent {
        ShareMateTheme {
          ReceiptHistoryFlow(
              photo,
              ReceiptReader { items },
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
    }

    /** Opens the scan sheet, chooses the photo and confirms it. */
    fun scan() {
      compose.onNodeWithText(string(R.string.scan_receipt)).performClick()
      compose.onNodeWithTag(ReceiptScanSheetTestTags.SHEET).assertExists()
      compose.runOnIdle { photo.select(uri) }
      waitUntilIdle()
      compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
      waitUntilIdle()
    }

    fun waitUntilIdle() {
      compose.waitUntil(WAIT_TIMEOUT_MS) {
        photo.state.value.selection != null && !photo.state.value.busy
      }
    }

    fun close() {
      file.delete()
    }
  }

  private fun withScan(items: List<ReceiptItem>, test: ScanFlow.() -> Unit) {
    val flow = ScanFlow(items)
    try {
      flow.test()
    } finally {
      flow.close()
    }
  }

  @Test
  fun aScanWithoutItemsShowsTheScreenAndTheManualPathOpensAnEmptyReview() =
      withScan(emptyList()) {
        scan()

        compose.onNodeWithTag(ReceiptUnreadableTestTags.SCREEN).assertExists()
        compose.onNodeWithTag(ReceiptUnreadableTestTags.ERROR).assertDoesNotExist()
        compose.onNodeWithTag(ReceiptUnreadableTestTags.MANUAL).performScrollTo().performClick()
        compose.waitUntil(WAIT_TIMEOUT_MS) { photo.state.value.confirmed }

        compose.onNodeWithText(string(R.string.staging_title)).assertIsDisplayed()
        compose.onNodeWithTag(StagingTestTags.EMPTY).assertExists()
        compose.onNodeWithTag(ReceiptUnreadableTestTags.SCREEN).assertDoesNotExist()
      }

  @Test
  fun aRejectedReplacementPhotoSaysWhyAndKeepsTheScreen() =
      withScan(emptyList()) {
        scan()
        compose.onNodeWithTag(ReceiptUnreadableTestTags.SCREEN).assertExists()

        // "Choose another photo" returns an image over the pixel limit.
        compose.runOnIdle { photo.select(TOO_LARGE) }
        waitUntilIdle()

        compose.onNodeWithTag(ReceiptUnreadableTestTags.SCREEN).assertExists()
        compose
            .onNodeWithTag(ReceiptUnreadableTestTags.ERROR)
            .performScrollTo()
            .assert(
                hasText(
                    compose.activity.getString(
                        R.string.photo_picker_pixel_limit, MAX_INPUT_PHOTO_PIXELS / 1_000_000)))
        assertEquals(uri, photo.state.value.selection?.uri)
      }

  @Test
  fun aReadReceiptThatCannotBeSavedReportsASaveFailureNotAnUnreadablePhoto() =
      withScan(listOf(ReceiptItem("Milk", 150))) {
        retainFails = true
        scan()

        compose.onNodeWithTag(ReceiptUnreadableTestTags.SCREEN).assertDoesNotExist()
        compose.onNodeWithText(string(R.string.receipt_scan_save_failed)).assertExists()
        compose.onNodeWithText(string(R.string.receipt_unreadable)).assertDoesNotExist()
        assertFalse(photo.state.value.confirmed)

        // Once saving works again, confirming the same photo opens its review.
        retainFails = false
        compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
        compose.waitUntil(WAIT_TIMEOUT_MS) { photo.state.value.confirmed }
        compose.onNodeWithText(string(R.string.staging_title)).assertIsDisplayed()
      }

  @Test
  fun aManualDraftThatCannotBeSavedStaysOnTheScreenWithTheReason() =
      withScan(emptyList()) {
        scan()
        retainFails = true

        compose.onNodeWithTag(ReceiptUnreadableTestTags.MANUAL).performScrollTo().performClick()
        waitUntilIdle()

        compose.onNodeWithTag(ReceiptUnreadableTestTags.SCREEN).assertExists()
        compose
            .onNodeWithTag(ReceiptUnreadableTestTags.ERROR)
            .performScrollTo()
            .assert(hasText(string(R.string.receipt_scan_save_failed)))
        assertFalse(photo.state.value.confirmed)
      }

  private companion object {
    const val WAIT_TIMEOUT_MS = 10_000L
    const val TOO_LARGE = "content://media/too-large"
  }
}
