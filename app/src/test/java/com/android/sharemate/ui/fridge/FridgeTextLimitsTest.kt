// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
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
import com.android.sharemate.model.item.FieldEdit
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.product.ProductDetails
import com.android.sharemate.model.product.ProductLookupResult
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import com.android.sharemate.ui.navigation.AddItemMethod
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Length limits of the item form: typed and pasted texts are cut, older long values are refused.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FridgeTextLimitsTest {
  private val owner = ViewModelStore()
  private val items = FakeItemRepository()
  private var product = ProductDetails("0012345678905", "Milk", "Farm")
  private lateinit var vm: FridgeViewModel

  @Before
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher())
    vm =
        FridgeViewModel(
            items,
            RefusedWriteExplainer(items, REFUSAL_READ_TIMEOUT_MS),
            USER,
            HOUSEHOLD,
            FoodImageSelector(
                object : FoodImageRepository {
                  override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
                }),
            BarcodeScanner { BarcodeScanResult.Found(product.barcode) },
            object : ProductCatalogRepository {
              override suspend fun lookupByBarcode(barcode: String) =
                  ProductLookupResult.Found(product)
            },
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            pseudoRepository = testPseudoRepository(),
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null)
    owner.put("fridge", vm)
  }

  @After
  fun tearDown() {
    owner.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun pastedNameIsCutToTheLimit() = runTest {
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName(SCRIPT.repeat(SCRIPT_REPEATS))
    assertEquals(TextLimits.ITEM_NAME, vm.uiState.value.itemName.length)
    assertEquals(
        SCRIPT.repeat(SCRIPT_REPEATS).take(TextLimits.ITEM_NAME), vm.uiState.value.itemName)
  }

  @Test
  fun nameAtTheLimitIsKeptAndSaved() = runTest {
    val name = "a".repeat(TextLimits.ITEM_NAME)
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName(name)
    assertEquals(name, vm.uiState.value.itemName)
    vm.saveItem()
    runCurrent()
    assertEquals(name, items.addedItems.single().name)
  }

  @Test
  fun nameJustOverTheLimitLosesOnlyTheExtraCodePoint() = runTest {
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("a".repeat(TextLimits.ITEM_NAME + 1))
    assertEquals("a".repeat(TextLimits.ITEM_NAME), vm.uiState.value.itemName)
  }

  @Test
  fun emojiAreCountedAsOneCharacterAndNeverSplit() = runTest {
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("🍎".repeat(TextLimits.ITEM_NAME + 10))
    assertEquals("🍎".repeat(TextLimits.ITEM_NAME), vm.uiState.value.itemName)
  }

  @Test
  fun typingAfterAnErrorClearsItEvenWhenTheTextIsCut() = runTest {
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.saveItem()
    assertEquals(FridgeFormError.NAME_REQUIRED, vm.uiState.value.formError)
    vm.updateName(SCRIPT.repeat(SCRIPT_REPEATS))
    assertNull(vm.uiState.value.formError)
  }

  @Test
  fun scannedProductNameIsCutToTheLimit() = runTest {
    product = ProductDetails(product.barcode, "p".repeat(TextLimits.ITEM_NAME * 2), "Farm")
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.confirmBarcodeImage("file:///photo")
    assertEquals("p".repeat(TextLimits.ITEM_NAME), vm.uiState.value.itemName)
    assertNull(vm.uiState.value.barcodeLookupError)
  }

  @Test
  fun scannedProductNameWithinTheLimitIsUnchanged() = runTest {
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.confirmBarcodeImage("file:///photo")
    assertEquals("Milk — Farm", vm.uiState.value.itemName)
  }

  @Test
  fun oldLongNameStaysEditableUntilItsNameIsTouched() = runTest {
    items.emitItems(listOf(legacy(name = "n".repeat(LEGACY_LENGTH))))
    runCurrent()
    vm.openEditItemDialog(LEGACY_ID)
    runCurrent()
    assertEquals("n".repeat(LEGACY_LENGTH), vm.uiState.value.itemName)
    vm.updateQuantity("3")
    vm.saveItem()
    runCurrent()
    assertNull(vm.uiState.value.formError)
    assertEquals(FieldEdit.Unchanged, items.edits.single().second.name)
    assertEquals(FieldEdit.Changed(3), items.edits.single().second.quantity)
  }

  @Test
  fun touchingAnOldLongNameCutsItToTheLimitBeforeItIsSaved() = runTest {
    items.emitItems(listOf(legacy(name = "n".repeat(LEGACY_LENGTH))))
    runCurrent()
    vm.openEditItemDialog(LEGACY_ID)
    runCurrent()
    vm.updateName(vm.uiState.value.itemName)
    vm.saveItem()
    runCurrent()
    assertEquals(
        "n".repeat(TextLimits.ITEM_NAME),
        (items.edits.single().second.name as FieldEdit.Changed).value)
    assertNull(vm.uiState.value.formError)
  }

  @Test
  fun validationReportsANameOverTheLimitAndAcceptsTheLimit() {
    val name = "a".repeat(TextLimits.ITEM_NAME)
    assertNull(validateItemTexts(name))
    assertNull(validateItemTexts(""))
    assertEquals(FridgeFormError.NAME_TOO_LONG, validateItemTexts(name + "a"))
    assertNull(validateItemTexts("🍎".repeat(TextLimits.ITEM_NAME)))
  }

  @Test
  fun pastedQuantityIsCutAndRefusedWithoutOverflowing() = runTest {
    val pi = "3141592653589793238462643383279502884197169399375105820974944592307816406286"
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.updateQuantity(pi)
    assertEquals(pi.take(ItemQuantity.MAX_INPUT_LENGTH), vm.uiState.value.itemQuantity)
    vm.saveItem()
    runCurrent()
    assertEquals(FridgeFormError.INVALID_QUANTITY, vm.uiState.value.formError)
    assertTrue(items.addedItems.isEmpty())
  }

  @Test
  fun quantityCanBeCorrectedAfterAnInvalidPaste() = runTest {
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.updateQuantity("9".repeat(40))
    vm.saveItem()
    runCurrent()
    assertEquals(FridgeFormError.INVALID_QUANTITY, vm.uiState.value.formError)
    vm.updateQuantity("")
    assertNull(vm.uiState.value.formError)
    vm.updateQuantity("1")
    vm.saveItem()
    runCurrent()
    assertNull(vm.uiState.value.formError)
    assertEquals(1, items.addedItems.single().quantity)
  }

  @Test
  fun quantityBoundsAreInclusive() = runTest {
    for ((input, expected) in
        listOf("1" to 1, "9999" to ItemQuantity.MAX, "10000" to null, "0" to null)) {
      vm.openAddItemDialog(AddItemMethod.MANUAL)
      vm.updateName("Milk")
      vm.updateQuantity(input)
      vm.saveItem()
      runCurrent()
      assertEquals(expected, items.addedItems.lastOrNull()?.quantity?.takeIf { expected != null })
      if (expected == null) {
        assertEquals(FridgeFormError.INVALID_QUANTITY, vm.uiState.value.formError)
        vm.dismissAddItemDialog()
      }
    }
    assertEquals(listOf(1, ItemQuantity.MAX), items.addedItems.map { it.quantity })
  }

  @Test
  fun oldQuantityOverTheMaximumStaysEditableUntilItIsChanged() = runTest {
    items.emitItems(listOf(legacy().copy(quantity = ItemQuantity.MAX + 1)))
    runCurrent()
    vm.openEditItemDialog(LEGACY_ID)
    vm.updateName("Renamed")
    vm.saveItem()
    runCurrent()
    assertNull(vm.uiState.value.formError)
    assertEquals(FieldEdit.Changed("Renamed"), items.edits.single().second.name)
    assertEquals(FieldEdit.Unchanged, items.edits.single().second.quantity)

    vm.openEditItemDialog(LEGACY_ID)
    vm.updateQuantity((ItemQuantity.MAX + 1).toString() + "0")
    vm.saveItem()
    runCurrent()
    assertEquals(FridgeFormError.INVALID_QUANTITY, vm.uiState.value.formError)
    vm.updateQuantity(ItemQuantity.MAX.toString())
    vm.saveItem()
    runCurrent()
    assertEquals(FieldEdit.Changed(ItemQuantity.MAX), items.edits.last().second.quantity)
  }

  private fun legacy(name: String = "Old", category: ItemCategory? = null) =
      Item(
          id = LEGACY_ID,
          name = name,
          ownerId = USER,
          householdId = HOUSEHOLD,
          category = category,
          sharing = ItemSharing.SHARED)

  private companion object {
    const val USER = "user"
    const val HOUSEHOLD = "household"
    const val LEGACY_ID = "legacy"
    const val LEGACY_LENGTH = 200
    const val SCRIPT = "According to all known laws of aviation, there is no way a bee should fly. "
    const val SCRIPT_REPEATS = 50
  }
}
