// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.test.espresso.Espresso
import com.android.sharemate.model.image.TemporaryPhotoStore
import com.android.sharemate.ui.photo.PhotoPage
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.theme.ShareMateTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The "Scan purchase receipt" bottom sheet, first page of the receipt photo picker. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-rUS")
class ReceiptScanSheetTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  private var photos = 0
  private var galleries = 0
  private var purchases = 0

  private fun showContent(
      busy: Boolean = false,
      error: String? = null,
      purchase: Boolean = true,
  ) {
    compose.setContent {
      ShareMateTheme {
        Column {
          ReceiptScanSheetContent(
              busy = busy,
              error = error,
              onTakePhoto = { photos++ },
              onChooseGallery = { galleries++ },
              onPurchase = if (purchase) ({ purchases++ }) else null)
        }
      }
    }
  }

  @Test
  fun showsTheTitleTheHintAndBothOptionsWhichStartTheirSource() {
    showContent()

    compose.onNodeWithText("Scan purchase receipt").assertIsDisplayed()
    compose
        .onNodeWithText("Take a clear photo of the entire receipt or choose one from your gallery.")
        .assertIsDisplayed()
    compose.onNodeWithText("Use your camera to scan the receipt").assertIsDisplayed()
    compose.onNodeWithText("Select an existing receipt photo").assertIsDisplayed()
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).performClick()
    compose.onNodeWithTag(PhotoPickerTestTags.GALLERY).performClick()
    compose.onNodeWithTag(ReceiptScanSheetTestTags.BARCODE).performClick()

    assertEquals(listOf(1, 1, 1), listOf(photos, galleries, purchases))
  }

  @Test
  fun whileBusyItShowsProgressAndTheOptionsAreOff() {
    showContent(busy = true)

    compose.onNodeWithTag(PhotoPickerTestTags.LOADING).assertExists()
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).assertIsNotEnabled()
    compose.onNodeWithTag(PhotoPickerTestTags.GALLERY).assertIsNotEnabled()
    compose.onNodeWithTag(ReceiptScanSheetTestTags.BARCODE).assertIsNotEnabled()
  }

  @Test
  fun showsWhyTheLastPhotoCouldNotBeUsed() {
    showContent(error = "Unable to use this photo.")

    compose
        .onNodeWithTag(ReceiptScanSheetTestTags.ERROR)
        .assertTextEquals("Unable to use this photo.")
    compose.onNodeWithTag(PhotoPickerTestTags.LOADING).assertDoesNotExist()
    compose.onNodeWithTag(PhotoPickerTestTags.CAMERA).assertIsEnabled()
  }

  @Test
  fun hasNoBarcodeLinkWithoutABarcodePurchase() {
    showContent(purchase = false)

    compose.onNodeWithTag(ReceiptScanSheetTestTags.BARCODE).assertDoesNotExist()
  }

  /** Opens the sheet on a picker whose gallery returns a photo at once. */
  private fun showSheet(): PhotoPickerViewModel {
    val picker = PhotoPickerViewModel(TestPhotoStore(), SavedStateHandle())
    val owner =
        object : ActivityResultRegistryOwner {
          override val activityResultRegistry =
              object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                  if (contract is ActivityResultContracts.PickVisualMedia)
                      dispatchResult<Uri?>(requestCode, Uri.parse("content://gallery/receipt"))
                }
              }
        }
    compose.setContent {
      CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
        ShareMateTheme { ReceiptScanSheet(picker) { purchases++ } }
      }
    }
    compose.runOnIdle { picker.open() }
    compose.onNodeWithTag(ReceiptScanSheetTestTags.SHEET).assertExists()
    return picker
  }

  @Test
  fun aGalleryPhotoMovesThePickerToItsPreview() {
    val picker = showSheet()

    compose.onNodeWithTag(PhotoPickerTestTags.GALLERY).performClick()
    compose.waitUntil { !picker.state.value.busy && picker.state.value.selection != null }

    assertEquals(PhotoPage.PREVIEW, picker.state.value.page)
  }

  @Test
  fun backClosesThePicker() {
    val picker = showSheet()

    Espresso.pressBackUnconditionally()
    compose.waitForIdle()

    assertFalse(picker.state.value.visible)
  }

  @Test
  fun theBarcodeLinkClosesThePickerThenStartsAPurchase() {
    val picker = showSheet()

    compose.onNodeWithTag(ReceiptScanSheetTestTags.BARCODE).performClick()
    compose.waitForIdle()

    assertFalse(picker.state.value.visible)
    assertEquals(1, purchases)
  }

  /** Imports every gallery photo as one small PNG in the cache. */
  private class TestPhotoStore : TemporaryPhotoStore {
    private val uri: String

    init {
      val file =
          File.createTempFile("receipt-scan", ".png", RuntimeEnvironment.getApplication().cacheDir)
      val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
      file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
      bitmap.recycle()
      uri = Uri.fromFile(file).toString()
    }

    override suspend fun createCapture() = uri

    override suspend fun importImage(uri: String) = this.uri

    override suspend fun validate(uri: String) = Unit

    override suspend fun delete(uri: String) = Unit
  }
}
