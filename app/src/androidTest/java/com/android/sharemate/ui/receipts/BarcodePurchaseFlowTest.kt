// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.receipts

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.R
import com.android.sharemate.model.barcode.BarcodeScanResult
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.product.ProductDetails
import com.android.sharemate.model.product.ProductLookupResult
import com.android.sharemate.model.staging.AndroidInventorySubmissionStore
import com.android.sharemate.model.staging.ReceiptDetails
import com.android.sharemate.model.staging.StagedItem
import com.android.sharemate.ui.photo.PhotoPickerTestTags
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.staging.StagedItemEditTestTags
import com.android.sharemate.ui.staging.StagingTestTags
import com.android.sharemate.utils.FirebaseEmulator
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Barcode scans in the receipt editor of [ReceiptsScreen], the flow the app shows. */
@RunWith(AndroidJUnit4::class)
class BarcodePurchaseFlowTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @Before
  fun configureFirebaseBeforeOpeningHistory() {
    FirebaseEmulator.auth
    FirebaseEmulator.firestore
  }

  /**
   * A found product is added; a cancelled scan and every lookup failure (not found, no details,
   * network failure, unreadable photo) show their message and keep the rows, and a manual row can
   * still be added. Kept changes reach the saved draft.
   */
  @Test
  fun cancelledAndFailedScansRetainRowsAndAllowManualEntry() {
    val owner = UUID.randomUUID().toString()
    val home = UUID.randomUUID().toString()
    val id = UUID.randomUUID().toString()
    val store = AndroidInventorySubmissionStore(compose.activity)
    runBlocking {
      store.save(
          InventorySubmission(
              id, owner, home, listOf(StagedItem("bread", "Bread", 1, 300)), draft = true))
      store.saveDetails(ReceiptDetails(id, owner, home, "", System.currentTimeMillis()))
    }
    var lookups = 0
    var unreadable = false
    val scanner = BarcodeScanner {
      if (unreadable) BarcodeScanResult.NotFound else BarcodeScanResult.Found("7612345678901")
    }
    val catalog =
        object : ProductCatalogRepository {
          override suspend fun lookupByBarcode(barcode: String): ProductLookupResult {
            lookups++
            return when (lookups) {
              1 -> ProductLookupResult.Found(ProductDetails(barcode, "Scanned milk", null))
              2 -> ProductLookupResult.NotFound
              3 -> ProductLookupResult.Found(ProductDetails(barcode, null, null))
              else -> ProductLookupResult.Failure(ProductLookupResult.Reason.NETWORK)
            }
          }
        }
    compose.setContent {
      MaterialTheme {
        ReceiptsScreen(
            UnusedReceiptItems,
            owner,
            home,
            sharedHousehold = true,
            expenseRepository = UnusedReceiptExpenses,
            barcodeScanner = scanner,
            productCatalogRepository = catalog,
            receiptCloudRepository = UnusedReceiptCloud)
      }
    }
    compose.waitUntil(TIMEOUT) {
      compose.onAllNodesWithTag("receipt_card_$id").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithTag("receipt_card_$id").performClick()
    compose.waitUntil(TIMEOUT) {
      compose
          .onAllNodes(hasTestTag(StagingTestTags.ADD) and isEnabled())
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    val photo =
        ViewModelProvider(compose.activity)[
            "receipt-barcode-photo_${owner}_$home", PhotoPickerViewModel::class.java]
    val directory = File(compose.activity.cacheDir, "test-fixtures").apply { mkdirs() }
    val input = File.createTempFile("barcode-purchase", ".png", directory)
    try {
      val bitmap = Bitmap.createBitmap(IMAGE_SIZE, IMAGE_SIZE, Bitmap.Config.ARGB_8888)
      input.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it) }
      bitmap.recycle()
      val source =
          FileProvider.getUriForFile(
                  compose.activity, "${compose.activity.packageName}.test-fixtures", input)
              .toString()
      fun openScan() {
        // The barcode scanner is the "Scan barcode" button next to "Add item".
        compose
            .onNodeWithTag(StagedItemEditTestTags.SCAN_BARCODE)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        compose.onNodeWithTag(StagedItemEditTestTags.DIALOG).assertDoesNotExist()
      }
      fun confirmPhoto() {
        compose.runOnIdle { photo.select(source) }
        compose.waitUntil(TIMEOUT) {
          !photo.state.value.busy && photo.state.value.selection?.uri != null
        }
        compose.onNodeWithTag(PhotoPickerTestTags.CONFIRM).performScrollTo().performClick()
      }
      fun assertRow(name: String) {
        compose.onNodeWithTag(StagingTestTags.LIST).performScrollToNode(hasText(name))
        compose.onNodeWithText(name).assertExists()
      }
      openScan()
      confirmPhoto()
      compose.waitUntil(TIMEOUT) { !photo.state.value.visible }
      assertRow("Scanned milk")
      openScan()
      compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).performScrollTo().performClick()
      assertRow("Scanned milk")
      assertEquals(1, lookups)
      for (message in
          listOf(
              R.string.barcode_lookup_not_found,
              R.string.barcode_lookup_no_details,
              R.string.barcode_lookup_failed,
              R.string.barcode_lookup_unreadable)) {
        if (message == R.string.barcode_lookup_unreadable) compose.runOnIdle { unreadable = true }
        openScan()
        confirmPhoto()
        compose.waitUntil(TIMEOUT) {
          photo.state.value.confirmationFailed && !photo.state.value.busy
        }
        compose.onAllNodesWithText(compose.activity.getString(message)).onFirst().assertExists()
        compose.onNodeWithTag(PhotoPickerTestTags.CANCEL).performScrollTo().performClick()
        assertRow("Scanned milk")
      }
      assertEquals(4, lookups)
      compose.onNodeWithTag(StagingTestTags.ADD).performScrollTo().performClick()
      compose.onNodeWithTag(StagedItemEditTestTags.NAME).performTextInput("Manual oats")
      compose.onNodeWithTag(StagedItemEditTestTags.SAVE).assertIsNotEnabled()
      compose.onNodeWithTag(StagedItemEditTestTags.PRICE).performTextInput("2.40")
      compose.onNodeWithTag(StagedItemEditTestTags.SAVE).assertIsEnabled().performClick()
      compose.onNodeWithTag(StagedItemEditTestTags.DIALOG).assertDoesNotExist()
      assertRow("Manual oats")
      assertRow("Scanned milk")
      val screenshot = compose.onRoot().captureToImage().asAndroidBitmap()
      File(compose.activity.getExternalFilesDir(null), "barcode-purchase.png").outputStream().use {
        screenshot.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it)
      }
      screenshot.recycle()
      compose.onNodeWithTag(StagingTestTags.BACK).performClick()
      compose.onNodeWithTag("receipt_save_draft").performClick()
      compose.waitUntil(TIMEOUT) {
        compose.onAllNodesWithTag("receipt_card_$id").fetchSemanticsNodes().isNotEmpty()
      }
      val saved = runBlocking { checkNotNull(store.loadById(owner, home, id)) }
      assertEquals(
          setOf("Bread", "Scanned milk", "Manual oats"), saved.items.map { it.name }.toSet())
      assertEquals(3, saved.items.size)
    } finally {
      input.delete()
    }
  }

  private companion object {
    const val TIMEOUT = 10_000L
    const val IMAGE_SIZE = 8
    const val PNG_QUALITY = 100
  }
}
