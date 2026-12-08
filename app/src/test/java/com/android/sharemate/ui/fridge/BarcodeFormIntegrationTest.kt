// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.barcode.BarcodeScanResult
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.product.ProductDetails
import com.android.sharemate.model.product.ProductLookupResult
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import com.android.sharemate.ui.navigation.AddItemMethod
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BarcodeFormIntegrationTest {
  private val owner = ViewModelStore()
  private val items = FakeItemRepository()
  private val scanned = mutableListOf<String>()
  private val lookedUp = mutableListOf<String>()
  private var scan: suspend () -> BarcodeScanResult = { BarcodeScanResult.Found("0012345678905") }
  private var lookup: suspend () -> ProductLookupResult = { found("Milk", "Farm") }
  private lateinit var vm: FridgeViewModel

  @Before
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher())
    vm =
        FridgeViewModel(
            items,
            RefusedWriteExplainer(items, REFUSAL_READ_TIMEOUT_MS),
            "user",
            "household",
            FoodImageSelector(
                object : FoodImageRepository {
                  override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
                }),
            BarcodeScanner { uri ->
              scanned += uri
              scan()
            },
            object : ProductCatalogRepository {
              override suspend fun lookupByBarcode(barcode: String): ProductLookupResult {
                lookedUp += barcode
                return lookup()
              }
            },
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
    owner.put("fridge", vm)
    vm.openAddItemDialog(AddItemMethod.BARCODE)
    vm.updateName("Manual food")
    vm.updateCategory(ItemCategory.DAIRY)
    vm.updateQuantity("3")
    vm.updateExpirationDate("2027-01-01")
  }

  @After
  fun tearDown() {
    owner.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun readingAPhotoKeepsABarcodeFormOpenWhenThePhotoIsCancelledLater() = runTest {
    vm.dismissAddItemDialog()
    vm.openAddItemDialog(fromAddButton = AddItemMethod.BARCODE)
    assertTrue(vm.uiState.value.closeOnBarcodeCancel)
    lookup = { ProductLookupResult.NotFound }
    try {
      vm.confirmBarcodeImage("file:///private/photo.png")
      fail("The product is not in the catalog")
    } catch (_: BarcodeLookupException) {}
    // The lookup failed: the form stays, to type the item in instead.
    assertFalse(vm.uiState.value.closeOnBarcodeCancel)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
  }

  @Test
  fun confirmedImageUsesScannerAndCatalogAndOnlyReplacesEditableName() = runTest {
    vm.confirmBarcodeImage("file:///private/photo.png")
    assertEquals(listOf("file:///private/photo.png"), scanned)
    assertEquals(listOf("0012345678905"), lookedUp)
    assertEquals("Milk — Farm", vm.uiState.value.itemName)
    assertManualFieldsPreserved()
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertNull(vm.uiState.value.barcodeLookupError)
    assertTrue(items.addedItems.isEmpty())
    vm.updateName("Corrected milk")
    assertEquals("Corrected milk", vm.uiState.value.itemName)
    vm.updateName("Corrected milk — Farm")
    vm.saveItem()
    runCurrent()
    assertEquals("Corrected milk — Farm", items.addedItems.single().name)
    assertEquals(3, items.addedItems.single().quantity)
    assertEquals(ItemCategory.DAIRY, items.addedItems.single().category)
  }

  @Test
  fun partialCatalogDetailsAreTrimmedAndDoNotInventMissingFields() = runTest {
    for ((name, brand, expected) in
        listOf(
            Triple(" Milk ", null, "Milk"),
            Triple(null, " Farm ", "Farm"),
            Triple("Milk", "Milk", "Milk"))) {
      lookup = { found(name, brand) }
      vm.confirmBarcodeImage("file:///photo")
      assertEquals(expected, vm.uiState.value.itemName)
      assertManualFieldsPreserved()
    }
    lookup = { found(" ", null) }
    assertFailure(BarcodeLookupError.NO_DETAILS)
    assertEquals("Milk", vm.uiState.value.itemName)
  }

  @Test
  fun notFoundAndEveryCatalogFailurePreserveManualInputAndAllowRetry() = runTest {
    lookup = { ProductLookupResult.NotFound }
    assertFailure(BarcodeLookupError.NOT_FOUND)
    for (reason in
        ProductLookupResult.Reason.entries.filterNot {
          it == ProductLookupResult.Reason.SCANNER_FAILURE
        }) {
      lookup = { ProductLookupResult.Failure(reason) }
      assertFailure(
          if (reason == ProductLookupResult.Reason.INVALID_BARCODE) BarcodeLookupError.UNREADABLE
          else BarcodeLookupError.LOOKUP_FAILED)
    }
    lookup = { throw IOException("catalog unavailable") }
    assertFailure(BarcodeLookupError.LOOKUP_FAILED)
    assertEquals("Manual food", vm.uiState.value.itemName)
    assertManualFieldsPreserved()
    lookup = { found("Recovered", "Brand") }
    vm.confirmBarcodeImage("file:///same-photo")
    assertEquals("Recovered — Brand", vm.uiState.value.itemName)
    assertNull(vm.uiState.value.barcodeLookupError)
  }

  @Test
  fun unreadableImageNeverCallsCatalogAndDoesNotEraseDraft() = runTest {
    scan = { BarcodeScanResult.NotFound }
    assertFailure(BarcodeLookupError.UNREADABLE)
    assertTrue(lookedUp.isEmpty())
    assertEquals("Manual food", vm.uiState.value.itemName)
  }

  @Test
  fun scannerExceptionReportsTechnicalFailurePreservesDraftAndAllowsRetry() = runTest {
    scan = { throw IOException("private image access failed") }
    assertFailure(BarcodeLookupError.SCANNER_FAILED)
    assertTrue(lookedUp.isEmpty())
    assertEquals("Manual food", vm.uiState.value.itemName)
    assertManualFieldsPreserved()
    assertTrue(items.addedItems.isEmpty())

    scan = { BarcodeScanResult.Found("0012345678905") }
    vm.confirmBarcodeImage("file:///same-photo")
    assertEquals(listOf("file:///same-photo", "file:///same-photo"), scanned)
    assertEquals(listOf("0012345678905"), lookedUp)
    assertEquals("Milk — Farm", vm.uiState.value.itemName)
    assertNull(vm.uiState.value.barcodeLookupError)
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertManualFieldsPreserved()
  }

  @Test
  fun confirmationWaitsForLookupAndRejectsConcurrentSubmission() = runTest {
    val pending = CompletableDeferred<ProductLookupResult>()
    lookup = { pending.await() }
    val first = launch { vm.confirmBarcodeImage("file:///first") }
    runCurrent()
    assertTrue(vm.uiState.value.isScanningBarcode)
    assertFalse(first.isCompleted)
    try {
      vm.confirmBarcodeImage("file:///duplicate")
      fail("Concurrent confirmation must not start another lookup")
    } catch (_: CancellationException) {}
    assertEquals(listOf("file:///first"), scanned)
    vm.saveItem()
    runCurrent()
    assertTrue(items.addedItems.isEmpty())
    pending.complete(found("Milk", "Farm"))
    runCurrent()
    assertTrue(first.isCompleted)
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertEquals("Milk — Farm", vm.uiState.value.itemName)
  }

  @Test
  fun manualEditDuringLookupWinsOverLateCatalogResponse() = runTest {
    val pending = CompletableDeferred<ProductLookupResult>()
    lookup = { pending.await() }
    launch { vm.confirmBarcodeImage("file:///photo") }
    runCurrent()
    vm.updateName("User correction")
    pending.complete(found("Catalog", "Brand"))
    runCurrent()
    assertEquals("User correction", vm.uiState.value.itemName)
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertNull(vm.uiState.value.barcodeLookupError)
  }

  @Test
  fun closingAndReopeningIgnoresLateResultFromOldForm() = runTest {
    val pending = CompletableDeferred<ProductLookupResult>()
    lookup = { withContext(NonCancellable) { pending.await() } }
    val operation = launch { vm.confirmBarcodeImage("file:///old") }
    runCurrent()
    vm.dismissAddItemDialog()
    vm.openAddItemDialog(AddItemMethod.BARCODE)
    vm.updateName("New draft")
    pending.complete(found("Old result", "Old brand"))
    runCurrent()
    assertTrue(operation.isCancelled)
    assertEquals("New draft", vm.uiState.value.itemName)
    assertNull(vm.uiState.value.barcodeLookupError)
    assertFalse(vm.uiState.value.isScanningBarcode)
    lookup = { found("Fresh", null) }
    vm.confirmBarcodeImage("file:///new")
    assertEquals("Fresh", vm.uiState.value.itemName)
  }

  @Test
  fun cancellationClearsLoadingWithoutReportingLookupFailure() = runTest {
    lookup = { throw CancellationException("form disposed") }
    try {
      vm.confirmBarcodeImage("file:///photo")
      fail("Cancellation must propagate")
    } catch (_: CancellationException) {}
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertNull(vm.uiState.value.barcodeLookupError)
    assertEquals("Manual food", vm.uiState.value.itemName)
    vm.dismissAddItemDialog()
    try {
      vm.confirmBarcodeImage("file:///closed")
      fail("Closed form must reject lookup")
    } catch (_: CancellationException) {}
    assertEquals(1, scanned.size)
  }

  @Test
  fun liveBarcodeIsLookedUpTrimmedWithoutThePhotoScannerAndFillsOnlyTheName() = runTest {
    vm.confirmBarcodeValue(" 0012345678905 ")
    assertTrue(scanned.isEmpty())
    assertEquals(listOf("0012345678905"), lookedUp)
    assertEquals("Milk — Farm", vm.uiState.value.itemName)
    assertEquals("0012345678905", vm.uiState.value.barcodeValue)
    assertManualFieldsPreserved()
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertNull(vm.uiState.value.barcodeLookupError)
    assertTrue(items.addedItems.isEmpty())
  }

  @Test
  fun blankLiveBarcodeIsUnreadableWithoutACatalogLookup() = runTest {
    try {
      vm.confirmBarcodeValue("   ")
      fail("A blank barcode cannot be looked up")
    } catch (_: BarcodeLookupException) {}
    assertEquals(BarcodeLookupError.UNREADABLE, vm.uiState.value.barcodeLookupError)
    assertTrue(lookedUp.isEmpty())
    assertEquals("Manual food", vm.uiState.value.itemName)
  }

  @Test
  fun failedLiveLookupKeepsTheBarcodeFormAndCanBeRetried() = runTest {
    vm.dismissAddItemDialog()
    vm.openAddItemDialog(fromAddButton = AddItemMethod.BARCODE)
    lookup = { ProductLookupResult.NotFound }
    try {
      vm.confirmBarcodeValue("0012345678905")
      fail("The product is not in the catalog")
    } catch (_: BarcodeLookupException) {}
    assertEquals(BarcodeLookupError.NOT_FOUND, vm.uiState.value.barcodeLookupError)
    assertFalse(vm.uiState.value.closeOnBarcodeCancel)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    lookup = { throw IOException("Offline") }
    try {
      vm.confirmBarcodeValue("0012345678905")
      fail("The catalog is unreachable")
    } catch (_: BarcodeLookupException) {}
    assertEquals(BarcodeLookupError.LOOKUP_FAILED, vm.uiState.value.barcodeLookupError)
    lookup = { found("Milk", null) }
    vm.confirmBarcodeValue("0012345678905")
    assertNull(vm.uiState.value.barcodeLookupError)
    assertEquals("Milk", vm.uiState.value.itemName)
  }

  @Test
  fun liveBarcodeIsRejectedOnceTheFormIsClosed() = runTest {
    vm.dismissAddItemDialog()
    try {
      vm.confirmBarcodeValue("0012345678905")
      fail("The form is closed")
    } catch (_: CancellationException) {}
    assertTrue(lookedUp.isEmpty())
  }

  private suspend fun assertFailure(expected: BarcodeLookupError) {
    try {
      vm.confirmBarcodeImage("file:///same-photo")
      fail("Failure must leave photo confirmation retryable")
    } catch (_: BarcodeLookupException) {}
    assertEquals(expected, vm.uiState.value.barcodeLookupError)
    assertFalse(vm.uiState.value.isScanningBarcode)
  }

  private fun assertManualFieldsPreserved() {
    assertEquals(ItemCategory.DAIRY, vm.uiState.value.itemCategory)
    assertEquals("3", vm.uiState.value.itemQuantity)
    assertEquals("2027-01-01", vm.uiState.value.expirationDateInput)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
  }

  private fun found(name: String?, brand: String?) =
      ProductLookupResult.Found(ProductDetails("0012345678905", name, brand))
}
