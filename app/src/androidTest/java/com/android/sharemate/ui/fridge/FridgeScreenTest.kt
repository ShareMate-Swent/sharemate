// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.sharemate.R
import com.android.sharemate.ShareMateApplication
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.InventorySubmission
import com.android.sharemate.model.item.InventorySubmissionStatus
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemEdit
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemImageUpdateResult
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemServerRead
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.ItemWrite
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FirebaseExpirationPreferencesRepository
import com.android.sharemate.model.user.PseudoRepository
import com.android.sharemate.resources.C
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.theme.ShareMateTheme
import com.android.sharemate.utils.FirebaseEmulator
import java.util.Date
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the real ViewModel and dynamic controls without Firebase or network access. */
@RunWith(AndroidJUnit4::class)
class FridgeScreenTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
  private lateinit var repository: ScreenItemRepository
  private lateinit var viewModel: FridgeViewModel

  @Test
  fun compactToolbarCreatesAnItemAndShowsItsQuantityInTheList() {
    showScreen(emptyList())
    compose.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    compose.onNodeWithTag(C.Tag.fridge_name_input).performTextInput("Milk")
    compose.onNodeWithTag(C.Tag.fridge_quantity_input).performTextReplacement("2")
    compose.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertDoesNotExist()
    item("saved").assertIsDisplayed()
    compose.onNodeWithText("Milk").assertIsDisplayed()
    compose.onNodeWithText("Qty: 2 units").assertIsDisplayed()
    compose.runOnIdle {
      val saved = repository.inventory.value.single()
      assertEquals("Milk", saved.name)
      assertEquals(2, saved.quantity)
      assertEquals("alice", saved.ownerId)
      assertEquals("household", saved.householdId)
    }
  }

  @Test
  fun manualFormShowsTheBundledCategoryAndKeepsNoCategoryAfterRename() {
    showScreen(items = emptyList())
    compose.runOnIdle { viewModel.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL) }
    val name = compose.onNodeWithTag(C.Tag.fridge_name_input)
    val category = compose.onNodeWithTag(C.Tag.fridge_category_input)
    name.performTextReplacement("chips salee")
    category
        .performScrollTo()
        .assertTextContains(compose.activity.getString(R.string.fridge_category_pantry))
    name.performScrollTo().performTextReplacement("beurre doux")
    category
        .performScrollTo()
        .assertTextContains(compose.activity.getString(R.string.fridge_category_dairy))

    category.performClick()
    compose.onNodeWithTag(C.Tag.fridgeCategoryOption(null)).performClick()
    name.performScrollTo().performTextReplacement("chips salee")
    category
        .performScrollTo()
        .assertTextContains(compose.activity.getString(R.string.fridge_category_none))
    compose.onNodeWithTag(C.Tag.fridge_save_item).performClick()
    compose.runOnIdle {
      val saved = repository.inventory.value.single()
      assertEquals("chips salee", saved.name)
      assertNull(saved.category)
    }
  }

  @Test
  fun queuedStatusActionsRetainRecordsAndRejectionRestoresAnEditableCard() {
    showScreen()
    compose.onNodeWithTag(C.Tag.fridgeItemActions("carrot")).performScrollTo().performClick()
    compose.onNodeWithTag(C.Tag.fridge_eaten_prefix + "carrot").performClick()
    item("carrot").assertDoesNotExist()
    compose.onNodeWithTag(C.Tag.fridgeItemActions("banana")).performScrollTo().performClick()
    compose.onNodeWithTag(C.Tag.fridge_discard_prefix + "banana").performClick()
    item("banana").assertDoesNotExist()
    compose.runOnIdle {
      assertEquals(
          listOf("carrot" to ItemStatus.EATEN, "banana" to ItemStatus.DISCARDED),
          repository.statusChanges)
      assertEquals(3, viewModel.uiState.value.items.size)
      assertTrue(viewModel.uiState.value.pendingStatusIds.isEmpty())
      assertTrue(repository.confirmations.none { it.isCompleted })
      repository.inventory.value =
          repository.inventory.value.map {
            if (it.id == "carrot") it.copy(status = ItemStatus.ACTIVE) else it
          }
      repository.confirmations.first().complete(Result.failure(IllegalStateException("Denied")))
    }
    item("carrot").performScrollTo().assertIsDisplayed()
    // The refusal is explained by one server read; this repository's read fails, so the generic
    // one.
    compose.waitUntil { viewModel.uiState.value.refusalNotices.isNotEmpty() }
    compose.onNodeWithTag(C.Tag.fridge_refusal_notice).assertIsDisplayed()
    compose.runOnIdle {
      assertEquals(
          ItemStatus.DISCARDED, viewModel.uiState.value.items.first { it.id == "banana" }.status)
    }
    compose.onNodeWithTag(C.Tag.fridgeItemActions("carrot")).performScrollTo().performClick()
    compose.onNodeWithTag(C.Tag.fridge_edit_prefix + "carrot").performClick()
    compose.onNodeWithTag(C.Tag.fridge_add_dialog).assertIsDisplayed()
  }

  @Test
  fun sortMenuChangesTheRenderedOrder() {
    showScreen()
    openSort(R.string.fridge_sort_expiration_date)
    compose
        .onNodeWithText(compose.activity.getString(R.string.fridge_sort_expiration_date))
        .assertIsSelected()
    compose
        .onNodeWithText(compose.activity.getString(R.string.fridge_sort_name))
        .assertIsNotSelected()
    compose
        .onNodeWithText(compose.activity.getString(R.string.fridge_sort_expiration_date))
        .performClick()
    assertItemOrder("carrot", "banana", "apple")

    openSort(R.string.fridge_sort_expiration_date)
    compose.onNodeWithText(compose.activity.getString(R.string.fridge_sort_name)).performClick()
    assertItemOrder("apple", "banana", "carrot")

    openSort(R.string.fridge_sort_name)
    compose.onNodeWithText(compose.activity.getString(R.string.fridge_sort_name)).assertIsSelected()
    compose
        .onNodeWithText(compose.activity.getString(R.string.fridge_sort_expiration_date))
        .assertIsNotSelected()
        .performClick()
    assertItemOrder("carrot", "banana", "apple")
  }

  @Test
  fun categoryChipsFilterItemsAndCanBeCleared() {
    showScreen()
    compose
        .onNodeWithTag(C.Tag.fridgeFilterCategory(ItemCategory.FRUITS))
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
    compose.onNodeWithTag(C.Tag.fridgeFilterCategory(ItemCategory.FRUITS)).assertIsSelected()
    item("banana").assertIsDisplayed()
    item("apple").assertIsDisplayed()
    item("carrot").assertDoesNotExist()

    compose.onNodeWithTag(C.Tag.fridge_filter_category_all).performScrollTo().performClick()
    compose.onNodeWithTag(C.Tag.fridgeFilterCategory(ItemCategory.FRUITS)).assertIsNotSelected()
    compose.onNodeWithTag(C.Tag.fridge_filter_category_all).assertIsSelected()
    assertItemOrder("carrot", "banana", "apple")
  }

  @Test
  fun searchFiltersItemsAndCanBeClearedWithoutClearingCategory() {
    showScreen()
    val fruits = compose.onNodeWithTag(C.Tag.fridgeFilterCategory(ItemCategory.FRUITS))
    fruits.performScrollTo().performClick()
    val search = compose.onNodeWithTag(C.Tag.fridge_search)

    search.performTextReplacement("AN")
    item("banana").assertIsDisplayed()
    item("apple").assertDoesNotExist()
    item("carrot").assertDoesNotExist()

    search.performTextReplacement("carrot")
    compose
        .onNodeWithTag(C.Tag.fridge_empty)
        .assertIsDisplayed()
        .assertTextEquals(compose.activity.getString(R.string.fridge_search_no_results))
    compose
        .onNodeWithContentDescription(compose.activity.getString(R.string.fridge_search_clear))
        .performClick()

    fruits.assertIsSelected()
    item("banana").assertIsDisplayed()
    item("apple").assertIsDisplayed()
    item("carrot").assertDoesNotExist()
  }

  @Test
  fun emptySearchActionClearsBothQueryAndCategory() {
    showScreen()
    compose
        .onNodeWithTag(C.Tag.fridgeFilterCategory(ItemCategory.FRUITS))
        .performScrollTo()
        .performClick()
    compose.onNodeWithTag(C.Tag.fridge_search).performTextReplacement("missing")
    compose.onNodeWithTag(C.Tag.fridge_empty).assertIsDisplayed()

    compose
        .onNodeWithText(compose.activity.getString(R.string.fridge_clear_search_and_filters))
        .performClick()

    compose
        .onNodeWithContentDescription(compose.activity.getString(R.string.fridge_search_clear))
        .assertDoesNotExist()
    compose.onNodeWithTag(C.Tag.fridge_filter_category_all).assertIsSelected()
    item("carrot").assertIsDisplayed()
    item("banana").assertIsDisplayed()
  }

  @Test
  fun ownerAndCategoryFiltersCombineAndShowAnEmptyResult() {
    showScreen()
    filterChip("All owners").assertIsDisplayed().performClick()
    compose.onNodeWithTag(C.Tag.fridgeFilterOwner("alice")).performClick()
    item("banana").assertIsDisplayed()
    item("carrot").assertDoesNotExist()
    item("apple").assertDoesNotExist()

    compose
        .onNodeWithTag(C.Tag.fridgeFilterCategory(ItemCategory.VEGETABLES))
        .performScrollTo()
        .performClick()
    compose
        .onNodeWithTag(C.Tag.fridge_empty)
        .assertIsDisplayed()
        .assertTextEquals(compose.activity.getString(R.string.fridge_empty_filtered))
    item("banana").assertDoesNotExist()

    compose.onNodeWithText(compose.activity.getString(R.string.fridge_clear_filters)).performClick()
    compose.runOnIdle {
      assertEquals(null, viewModel.selectedCategory.value)
      assertEquals(null, viewModel.selectedOwnerId.value)
    }
    compose.onNodeWithTag(C.Tag.fridge_filter_category_all).assertIsSelected()
    compose.onNodeWithTag(C.Tag.fridge_empty).assertDoesNotExist()
    assertItemOrder("carrot", "banana", "apple")
  }

  @Test
  fun emptyInventoryDisablesFiltersButAllowsSortingAndAddingItems() {
    showScreen(emptyList())
    compose
        .onNodeWithTag(C.Tag.fridge_empty)
        .assertIsDisplayed()
        .assertTextEquals(compose.activity.getString(R.string.fridge_empty))
    compose.onNodeWithTag(C.Tag.fridge_filter_category_all).assertIsNotEnabled().assertIsSelected()
    filterChip("All owners").assertIsNotEnabled()
    openSort(R.string.fridge_sort_expiration_date)
    compose.onNodeWithText(compose.activity.getString(R.string.fridge_sort_name)).performClick()
    compose.runOnIdle { assertEquals(FridgeSortOrder.NAME, viewModel.sortOrder.value) }
    // Items are added from the bottom bar "+", not from the fridge screen (#635).
    compose
        .onNodeWithText(compose.activity.getString(R.string.fridge_add_item))
        .assertDoesNotExist()
  }

  private fun showScreen(items: List<Item> = inventory) {
    compose.runOnUiThread {
      repository = ScreenItemRepository(items)
      val imageRepository =
          object : FoodImageRepository {
            override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
          }
      viewModel =
          FridgeViewModel(
              repository,
              RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
              "alice",
              "household",
              FoodImageSelector(imageRepository),
              testBarcodeScanner(),
              testProductCatalogRepository(),
              pseudoRepository =
                  object : PseudoRepository {
                    override fun observePseudos(userIds: Set<String>) =
                        flowOf(userIds.associateWith { it.replaceFirstChar(Char::uppercase) })

                    override suspend fun getPseudo(userId: String): String? = null

                    override suspend fun setPseudo(userId: String, pseudo: String) = Unit
                  },
              expirationPreferences =
                  ExpirationPreferencesProvider(
                      FirebaseExpirationPreferencesRepository(FirebaseEmulator.firestore)),
              fridgeType = FridgeType.SHARED,
              memberNameRepository =
                  testMemberNameRepository(mapOf("alice" to "Alice", "bob" to "Bob")),
              currentUserDisplayName = null,
              categorySuggester =
                  (compose.activity.application as ShareMateApplication).foodCatalog,
          )
      compose.activity.viewModelStore.put("fridge-screen-test", viewModel)
    }
    compose.setContent { ShareMateTheme { FridgeScreen(viewModel = viewModel) } }
    compose.waitUntil(5_000) {
      !viewModel.uiState.value.isLoading && viewModel.visibleItems.value.size == items.size
    }
  }

  private fun item(id: String) = compose.onNodeWithTag("${C.Tag.fridge_item_prefix}$id")

  private fun filterChip(label: String) = compose.onNode(hasText(label) and isSelectable())

  private fun openSort(currentOption: Int) {
    val activity = compose.activity
    compose
        .onNodeWithText(
            activity.getString(R.string.fridge_sort_selected, activity.getString(currentOption)))
        .performClick()
  }

  private fun assertItemOrder(vararg ids: String) {
    val list = compose.onNodeWithTag(C.Tag.fridge_item_list)
    val indexForKey = list.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
    val indices = ids.map { indexForKey(it) }
    assertTrue(indices.all { it >= 0 })
    assertTrue(indices.zipWithNext().all { (first, second) -> first < second })
    ids.zip(indices).forEach { (id, index) ->
      list.performScrollToIndex(index)
      item(id).assertIsDisplayed()
    }
  }

  private class ScreenItemRepository(items: List<Item>) : ItemRepository {
    override suspend fun readItemFromServer(itemId: String): ItemServerRead = error("Not used")

    val inventory = MutableStateFlow(items)
    val statusChanges = mutableListOf<Pair<String, ItemStatus>>()
    val confirmations = mutableListOf<CompletableDeferred<Result<Unit>>>()

    override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> =
        error("Server inventory reads are not used in this test")

    override fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>> =
        inventory.map { items -> items.filter { it.householdId == householdId } }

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
    ): ItemImageUpdateResult = error("Not used in this test")

    override fun updateItem(itemId: String, edit: ItemEdit): ItemWrite =
        error("Not used in this test")

    override fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite {
      statusChanges += itemId to status
      inventory.value =
          inventory.value.map { if (it.id == itemId) it.copy(status = status) else it }
      val confirmation = CompletableDeferred<Result<Unit>>()
      confirmations += confirmation
      return ItemWrite.Queued(confirmation)
    }

    override fun deleteItemQueued(itemId: String): ItemWrite = error("Not used in this test")

    override fun addItem(item: Item): ItemAdd {
      inventory.value = inventory.value + item.copy(id = "saved")
      return ItemAdd.Queued("saved", CompletableDeferred(Result.success(Unit)))
    }
  }

  private val inventory =
      listOf(
          Item(
              id = "banana",
              name = "Banana",
              ownerId = "alice",
              householdId = "household",
              category = ItemCategory.FRUITS,
              expirationDate = Date(2_000)),
          Item(
              id = "carrot",
              name = "Carrot",
              ownerId = "bob",
              householdId = "household",
              category = ItemCategory.VEGETABLES,
              expirationDate = Date(1_000)),
          Item(
              id = "apple",
              name = "Apple",
              ownerId = "bob",
              householdId = "household",
              category = ItemCategory.FRUITS),
      )
}
