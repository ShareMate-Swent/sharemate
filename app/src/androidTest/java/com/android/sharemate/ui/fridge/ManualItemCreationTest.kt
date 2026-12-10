// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import android.graphics.Bitmap
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.R
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImage
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.InventorySubmissionStatus
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemEdit
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemImageUpdateResult
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemServerRead
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.text.limitedTo
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FirebaseExpirationPreferencesRepository
import com.android.sharemate.resources.C
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.theme.ShareMateTheme
import com.android.sharemate.utils.FirebaseEmulator
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ManualItemCreationTest {
  @get:Rule val composeTestRule = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun formClosesWithPlaceholderThenInventoryDisplaysTheImage() {
    val gate = CompletableDeferred<FoodImageSearchResult>()
    var calls = 0
    val repository = TestItemRepository()
    val viewModel =
        showManualEntryScreen(
            repository,
            object : FoodImageRepository {
              override suspend fun searchByTitle(title: String): FoodImageSearchResult {
                calls++
                return gate.await()
              }
            })
    val file = File(composeTestRule.activity.cacheDir, "manual-item-image.png")
    val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(Color.RED)
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    bitmap.recycle()
    try {
      composeTestRule.runOnIdle {
        viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL)
      }
      composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
      Espresso.closeSoftKeyboard()
      composeTestRule
          .onNodeWithTag(C.Tag.fridge_save_item)
          .assertIsDisplayed()
          .assertIsEnabled()
          .performClick()
      composeTestRule.waitUntil(5_000) {
        !viewModel.uiState.value.isAddItemDialogOpen && viewModel.uiState.value.items.size == 1
      }
      composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
      composeTestRule.onNodeWithTag(C.Tag.fridge_image_placeholder).assertIsDisplayed()
      composeTestRule.runOnIdle {
        assertNull(repository.submissions.single().image)
        assertFalse(gate.isCompleted)
        gate.complete(
            FoodImageSearchResult.Found(
                FoodImage(
                    url = file.toURI().toString(),
                    author = "Test author",
                    sourceName = "Test library",
                    sourceUrl = "https://example.org/source",
                    title = "Test milk",
                    license = "cc0",
                    licenseUrl = "https://creativecommons.org/publicdomain/zero/1.0/",
                    licenseVersion = "1.0",
                    authorUrl = null)))
      }
      composeTestRule.waitUntil(5_000) {
        composeTestRule.onAllNodesWithTag(C.Tag.fridge_image).fetchSemanticsNodes().isNotEmpty()
      }
      composeTestRule.onNodeWithTag(C.Tag.fridge_image).assertIsDisplayed()
      composeTestRule.onNodeWithTag(C.Tag.fridge_image_placeholder).assertDoesNotExist()
      // Recomposition and another form must not restart lookup for an existing card.
      composeTestRule.runOnIdle { viewModel.openAddItemDialog(AddItemMethod.MANUAL) }
      composeTestRule
          .onNodeWithTag(C.Tag.fridge_cancel_item)
          .assertIsDisplayed()
          .assertIsEnabled()
          .performClick()
      composeTestRule.runOnIdle {
        assertEquals(1, calls)
        assertEquals(
            file.toURI().toString(), viewModel.uiState.value.items.single().image?.reference)
      }
    } finally {
      gate.cancel()
      file.delete()
    }
  }

  @Test
  fun emptyNameIsRejectedAndValidItemIsRendered() {
    val repository = TestItemRepository()
    val viewModel = showManualEntryScreen(repository)
    val expirationDate = LocalDate.now().plusDays(30)
    val storedExpirationDate = ExpirationDates.toDate(expirationDate)
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_quantity_input)
        .assertIsDisplayed()
        .assertTextContains("1")
    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).assertIsEnabled().performClick()
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_form_error)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(composeTestRule.activity.getString(R.string.fridge_name_required))
    composeTestRule.runOnIdle { assertTrue(repository.submissions.isEmpty()) }

    composeTestRule
        .onNodeWithTag(C.Tag.fridge_name_input)
        .performScrollTo()
        .performTextInput("Milk")
    Espresso.closeSoftKeyboard()
    composeTestRule.onNodeWithTag(C.Tag.fridge_category_input).performScrollTo().performClick()
    composeTestRule.onNodeWithTag(C.Tag.fridgeCategoryOption(ItemCategory.DAIRY)).performClick()
    composeTestRule.pickExpirationDate(expirationDate)
    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).assertIsEnabled().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      viewModel.uiState.value.items.size == 1 && !viewModel.uiState.value.isAddItemDialogOpen
    }

    composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.fridge_empty).assertDoesNotExist()
    composeTestRule.onNodeWithTag("${C.Tag.fridge_item_prefix}test-item-1").assertIsDisplayed()
    composeTestRule.onNodeWithText("Milk").assertIsDisplayed()
    composeTestRule.onNodeWithText("Qty: 1 unit").assertIsDisplayed()
    composeTestRule
        .onNodeWithText(
            composeTestRule.activity.getString(
                R.string.fridge_card_expiration,
                ExpirationDates.formatCompact(storedExpirationDate)))
        .assertIsDisplayed()
    composeTestRule.runOnIdle {
      val expected =
          Item(
              name = "Milk",
              ownerId = "test-user",
              householdId = "test-household",
              expirationDate = storedExpirationDate,
              category = ItemCategory.DAIRY)
      assertEquals(listOf(expected), repository.submissions)
      assertEquals(listOf(expected.copy(id = "test-item-1")), viewModel.uiState.value.items)
    }
  }

  @Test
  fun enteredQuantityIsSavedWithTheNewItem() {
    val repository = TestItemRepository()
    val viewModel = showManualEntryScreen(repository)
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_quantity_input)
        .performScrollTo()
        .performTextReplacement("12")
    Espresso.closeSoftKeyboard()
    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      viewModel.uiState.value.items.size == 1 && !viewModel.uiState.value.isAddItemDialogOpen
    }
    composeTestRule.onNodeWithText("Milk").assertIsDisplayed()
    composeTestRule.runOnIdle {
      assertEquals(1, repository.submissions.size)
      assertEquals(12, repository.submissions.single().quantity)
      assertEquals(12, viewModel.uiState.value.items.single().quantity)
    }
  }

  @Test
  fun invalidQuantitiesShowValidationAndCanBeCorrected() {
    val repository = TestItemRepository()
    val viewModel = showManualEntryScreen(repository)
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
    // Non-digit text never reaches the form: see nonDigitQuantityTextIsRefusedByTheField.
    listOf("", "0", "10000", "2147483648").forEach { input ->
      composeTestRule
          .onNodeWithTag(C.Tag.fridge_quantity_input)
          .performScrollTo()
          .performTextReplacement(input)
      Espresso.closeSoftKeyboard()
      composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).assertIsEnabled().performClick()
      composeTestRule
          .onNodeWithTag(C.Tag.fridge_form_error)
          .performScrollTo()
          .assertIsDisplayed()
          .assertTextEquals(
              composeTestRule.activity.getString(
                  R.string.fridge_quantity_invalid, ItemQuantity.MIN, ItemQuantity.MAX))
      composeTestRule.runOnIdle {
        assertTrue(repository.submissions.isEmpty())
        assertTrue(viewModel.uiState.value.items.isEmpty())
        assertEquals(
            input.limitedTo(ItemQuantity.MAX_INPUT_LENGTH), viewModel.uiState.value.itemQuantity)
      }
    }
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_quantity_input)
        .performScrollTo()
        .performTextReplacement("4")
    Espresso.closeSoftKeyboard()
    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      viewModel.uiState.value.items.size == 1 && !viewModel.uiState.value.isAddItemDialogOpen
    }
    composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    composeTestRule.runOnIdle {
      assertEquals(1, repository.submissions.size)
      assertEquals(4, repository.submissions.single().quantity)
    }
  }

  @Test
  fun nonDigitQuantityTextIsRefusedByTheField() {
    val repository = TestItemRepository()
    val viewModel = showManualEntryScreen(repository)
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
    val quantity = composeTestRule.onNodeWithTag(C.Tag.fridge_quantity_input).performScrollTo()
    quantity.performTextReplacement("7")
    listOf("abc", "1.5", "-1", " 4 ", "7a").forEach { input ->
      quantity.performTextReplacement(input)
      composeTestRule.runOnIdle { assertEquals("7", viewModel.uiState.value.itemQuantity) }
    }
    quantity.assertTextContains("7")
    Espresso.closeSoftKeyboard()
    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) { repository.submissions.size == 1 }
    composeTestRule.runOnIdle { assertEquals(7, repository.submissions.single().quantity) }
  }

  @Test
  fun cancelDoesNotSaveAnItem() {
    val repository = TestItemRepository()
    val viewModel = showManualEntryScreen(repository)
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
    composeTestRule.onNodeWithTag(C.Tag.fridge_quantity_input).performTextReplacement("4")
    Espresso.closeSoftKeyboard()
    composeTestRule.onNodeWithTag(C.Tag.fridge_cancel_item).assertIsEnabled().performClick()

    composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.fridge_empty).assertIsDisplayed()
    composeTestRule.runOnIdle { assertTrue(repository.submissions.isEmpty()) }
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_quantity_input).assertTextContains("1")
    composeTestRule.onNodeWithTag(C.Tag.fridge_cancel_item).performClick()
  }

  @Test
  fun failedSaveRetainsTheFormAndAllowsRetry() {
    val repository = TestItemRepository().apply { returnNullOnAdd = true }
    val viewModel = showManualEntryScreen(repository)
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
    composeTestRule.onNodeWithTag(C.Tag.fridge_quantity_input).performTextReplacement("3")
    Espresso.closeSoftKeyboard()
    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      viewModel.uiState.value.formError == FridgeFormError.SAVE_FAILED
    }

    composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertIsDisplayed()
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_form_error)
        .performScrollTo()
        .assertIsDisplayed()
        .assertTextEquals(composeTestRule.activity.getString(R.string.fridge_save_failed))
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_name_input)
        .performScrollTo()
        .assertTextContains("Milk")
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_quantity_input)
        .performScrollTo()
        .assertTextContains("3")
    composeTestRule.runOnIdle {
      assertEquals(1, repository.submissions.size)
      assertTrue(viewModel.uiState.value.items.isEmpty())
      repository.returnNullOnAdd = false
    }

    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).assertIsEnabled().performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      viewModel.uiState.value.items.size == 1 && !viewModel.uiState.value.isAddItemDialogOpen
    }
    composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.fridge_form_error).assertDoesNotExist()
    composeTestRule.onNodeWithText("Milk").assertIsDisplayed()
    composeTestRule.runOnIdle {
      assertEquals(2, repository.submissions.size)
      assertEquals("Milk", viewModel.uiState.value.items.single().name)
      assertEquals(listOf(3, 3), repository.submissions.map { it.quantity })
      assertEquals(3, viewModel.uiState.value.items.single().quantity)
    }
  }

  @Test
  fun creationClosesTheFormAtOnceWhileTheServerHasNotAnswered() {
    val confirmation = CompletableDeferred<Result<Unit>>()
    val repository = TestItemRepository().apply { addConfirmation = confirmation }
    val viewModel = showManualEntryScreen(repository)
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
    composeTestRule.onNodeWithTag(C.Tag.fridge_quantity_input).performTextReplacement("6")
    Espresso.closeSoftKeyboard()
    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).performClick()

    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      viewModel.uiState.value.items.size == 1 && !viewModel.uiState.value.isAddItemDialogOpen
    }
    composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    composeTestRule.onNodeWithText("Milk").assertIsDisplayed()
    composeTestRule.runOnIdle {
      assertEquals(1, repository.submissions.size)
      assertEquals(6, repository.submissions.single().quantity)
      assertEquals(6, viewModel.uiState.value.items.single().quantity)
      confirmation.complete(Result.failure(IllegalStateException("Server denied")))
    }
    // A refusal after the form closed is explained on the fridge.
    composeTestRule
        .onNodeWithTag(C.Tag.fridge_creation_sync_error)
        .assertIsDisplayed()
        .assertTextEquals(
            composeTestRule.activity.getString(R.string.fridge_add_sync_failed, "Milk"))
  }

  @Test
  fun newItemIsPersonalUnlessSharedExplicitlyInASharedFridge() {
    val repository = TestItemRepository()
    val viewModel = showManualEntryScreen(repository, fridgeType = FridgeType.SHARED)
    for ((name, share) in listOf("Private milk" to false, "Shared bread" to true)) {
      composeTestRule.runOnIdle {
        viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL)
      }
      // The switch is the last row of a scrollable dialog, below the fields and their counters.
      composeTestRule
          .onNodeWithTag(C.Tag.fridge_share_switch)
          .performScrollTo()
          .assertIsDisplayed()
          .assertIsOff()
      composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput(name)
      Espresso.closeSoftKeyboard()
      if (share) {
        composeTestRule.onNodeWithTag(C.Tag.fridge_share_switch).performScrollTo().performClick()
        composeTestRule.onNodeWithTag(C.Tag.fridge_share_switch).assertIsOn()
      }
      composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).performClick()
      composeTestRule.waitUntil(5_000) { !viewModel.uiState.value.isAddItemDialogOpen }
    }
    composeTestRule.runOnIdle {
      assertEquals(
          listOf(ItemSharing.PERSONAL, ItemSharing.SHARED),
          repository.submissions.map { it.sharing })
    }
  }

  @Test
  fun privateFridgeDoesNotOfferToShareAnItem() {
    val repository = TestItemRepository()
    val viewModel = showManualEntryScreen(repository, fridgeType = FridgeType.PRIVATE)
    composeTestRule.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    composeTestRule.onNodeWithTag(C.Tag.fridge_add_dialog).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.fridge_share_switch).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
    Espresso.closeSoftKeyboard()
    composeTestRule.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    composeTestRule.waitUntil(5_000) { !viewModel.uiState.value.isAddItemDialogOpen }
    composeTestRule.runOnIdle {
      assertEquals(ItemSharing.PERSONAL, repository.submissions.single().sharing)
    }
  }

  private fun showManualEntryScreen(
      repository: TestItemRepository,
      imageRepository: FoodImageRepository =
          object : FoodImageRepository {
            override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
          },
      fridgeType: FridgeType = FridgeType.SHARED,
  ): FridgeViewModel {
    val viewModel =
        FridgeViewModel(
            repository,
            RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
            "test-user",
            "test-household",
            FoodImageSelector(imageRepository),
            testBarcodeScanner(),
            testProductCatalogRepository(),
            expirationPreferences =
                ExpirationPreferencesProvider(
                    FirebaseExpirationPreferencesRepository(FirebaseEmulator.firestore)),
            fridgeType = fridgeType,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
    composeTestRule.runOnUiThread {
      composeTestRule.activity.viewModelStore.put("manual-item-test", viewModel)
    }
    composeTestRule.setContent { ShareMateTheme { FridgeScreen(viewModel = viewModel) } }
    return viewModel
  }

  private class TestItemRepository : ItemRepository {
    override suspend fun readItemFromServer(itemId: String): ItemServerRead = error("Not used")

    private val items = MutableStateFlow<List<Item>>(emptyList())
    val submissions = mutableListOf<Item>()
    var returnNullOnAdd = false
    var addConfirmation: CompletableDeferred<Result<Unit>>? = null

    override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> =
        error("Server inventory reads are not used in this test")

    override fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>> =
        items.map { current ->
          current.filter {
            it.householdId == householdId &&
                (it.sharing == ItemSharing.SHARED || it.ownerId == userId)
          }
        }

    override fun addItems(submission: InventorySubmission): ItemWrite =
        error("Batch saves are not used in this test")

    override fun observeSubmission(
        submission: InventorySubmission
    ): kotlinx.coroutines.flow.Flow<InventorySubmissionStatus> =
        error("Submission observation is not used in this test")

    override suspend fun updateItemImageIfAbsent(
        itemId: String,
        expectedName: String?,
        image: ItemImage
    ): ItemImageUpdateResult {
      var result: ItemImageUpdateResult = ItemImageUpdateResult.Ignored
      items.update { current ->
        result = ItemImageUpdateResult.Ignored
        current.map {
          if (it.id == itemId &&
              (expectedName == null || it.name == expectedName) &&
              it.image == null) {
            result = ItemImageUpdateResult.Updated
            it.copy(image = image)
          } else it
        }
      }
      return result
    }

    override fun updateItem(itemId: String, edit: ItemEdit): ItemWrite =
        error("Not used in this test")

    override fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite =
        error("Not used in this test")

    override fun deleteItemQueued(itemId: String): ItemWrite = error("Not used in this test")

    override fun addItem(item: Item): ItemAdd {
      submissions += item
      if (returnNullOnAdd) return ItemAdd.Rejected(IllegalStateException("Rejected"))
      val itemId = "test-item-${submissions.size}"
      items.value += item.copy(id = itemId)
      return ItemAdd.Queued(itemId, addConfirmation ?: CompletableDeferred(Result.success(Unit)))
    }
  }
}
