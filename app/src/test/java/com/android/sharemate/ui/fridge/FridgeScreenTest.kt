// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.android.sharemate.R
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ExpiryStatus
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
import com.android.sharemate.model.item.RefusalReason
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import com.android.sharemate.model.user.FakePseudoRepository
import com.android.sharemate.resources.C
import com.android.sharemate.ui.theme.ShareMateTheme
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@Config(sdk = [28], qualifiers = "w360dp-h800dp")
@RunWith(RobolectricTestRunner::class)
class FridgeScreenTest {
  @get:Rule val composeRule = createComposeRule()

  private val testApplication
    get() = RuntimeEnvironment.getApplication()

  @Test
  fun phoneListShowsOneProductPerRowWithSquareThumbnailsAndQuantity() {
    val items =
        (1..4).map {
          Item(id = "$it", name = "Food $it", quantity = it, householdId = "household-1")
        }
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            modifier = androidx.compose.ui.Modifier.width(360.dp),
            uiState = FridgeUiState(items = items, fridgeType = FridgeType.SHARED),
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    val squares =
        items.map {
          composeRule
              .onNodeWithTag(C.Tag.fridgeProductSquare(it.id))
              .assertIsDisplayed()
              .fetchSemanticsNode()
              .boundsInRoot
        }
    squares.forEach { assertEquals(it.width, it.height, 1f) }
    squares.zipWithNext().forEach { (first, second) ->
      assertEquals(first.left, second.left, 1f)
      assertTrue(first.bottom < second.top)
    }
    composeRule.onAllNodesWithTag(C.Tag.fridge_image_placeholder).assertCountEquals(4)
    items.forEach {
      composeRule.onNodeWithText(it.name).assertIsDisplayed()
      composeRule
          .onNodeWithText("Qty: ${it.quantity} ${if (it.quantity == 1) "unit" else "units"}")
          .assertIsDisplayed()
      composeRule.onNodeWithTag(C.Tag.fridgeProductSquare(it.id)).assertIsDisplayed()
    }
  }

  @Test
  fun typeLabelFollowsTheFridgeType() {
    val type = mutableStateOf(FridgeType.PRIVATE)
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState = FridgeUiState(fridgeType = type.value),
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    composeRule
        .onNodeWithTag(C.Tag.fridge_type)
        .assertIsDisplayed()
        .assertTextEquals("Fridge type: Private")
    composeRule.runOnIdle { type.value = FridgeType.SHARED }
    composeRule
        .onNodeWithTag(C.Tag.fridge_type)
        .assertIsDisplayed()
        .assertTextEquals("Fridge type: Shared")
  }

  @Test
  fun expirySortGroupsUrgentItemsWhileNameSortUsesOneList() {
    val expired = itemExpiringIn(-1).copy(id = "expired", name = "Banana")
    val soon = itemExpiringIn(2).copy(id = "soon", name = "Carrot")
    val undated = soon.copy(id = "undated", name = "Apple", expirationDate = null)
    val sort = mutableStateOf(FridgeSortOrder.EXPIRATION_DATE)
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState =
                FridgeUiState(
                    fridgeType = FridgeType.PRIVATE,
                    items =
                        if (sort.value == FridgeSortOrder.NAME) listOf(undated, expired, soon)
                        else listOf(expired, soon, undated),
                ),
            expiryStatuses =
                mapOf(expired.id to ExpiryStatus.EXPIRED, soon.id to ExpiryStatus.SOON),
            sortOrder = sort.value,
            onBarcodeDetected = {})
      }
    }
    composeRule.onNodeWithText("Use soon").assertIsDisplayed()
    composeRule.onNodeWithText("Everything else").assertIsDisplayed()
    composeRule.onNodeWithText("Expired").assertIsDisplayed()
    composeRule.onNodeWithText("Expires soon").assertIsDisplayed()
    assertTrue(
        composeRule.onNodeWithText("Carrot").fetchSemanticsNode().boundsInRoot.bottom <
            composeRule.onNodeWithText("Everything else").fetchSemanticsNode().boundsInRoot.top)

    composeRule.runOnIdle { sort.value = FridgeSortOrder.NAME }
    composeRule.onNodeWithText("Use soon").assertDoesNotExist()
    composeRule.onNodeWithText("Everything else").assertDoesNotExist()
    assertTrue(
        composeRule.onNodeWithText("Apple").fetchSemanticsNode().boundsInRoot.bottom <
            composeRule.onNodeWithText("Banana").fetchSemanticsNode().boundsInRoot.top)
  }

  @Test
  fun clearFiltersResetsCategoryAndOwnerFromTheEmptyState() {
    val category = mutableStateOf<ItemCategory?>(ItemCategory.DAIRY)
    val owner = mutableStateOf<String?>("owner-1")
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState = FridgeUiState(fridgeType = FridgeType.SHARED),
            expiryStatuses = emptyMap(),
            selectedCategory = category.value,
            selectedOwnerId = owner.value,
            onCategoryFilterChange = { category.value = it },
            onOwnerFilterChange = { owner.value = it },
            onBarcodeDetected = {})
      }
    }
    composeRule.onNodeWithText("Clear filters").assertIsDisplayed().performClick()
    composeRule.runOnIdle {
      assertEquals(null, category.value)
      assertEquals(null, owner.value)
    }
    composeRule.onNodeWithText("Clear filters").assertDoesNotExist()
    composeRule.onNodeWithText("Your fridge is empty").assertIsDisplayed()
  }

  @Test
  fun searchEmptyStateCanClearTheQueryAndFilters() {
    val item = Item(id = "apple", name = "Apple", householdId = "household-1")
    val query = mutableStateOf("")
    val category = mutableStateOf<ItemCategory?>(ItemCategory.FRUITS)
    val owner = mutableStateOf<String?>("owner-1")
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState = FridgeUiState(items = listOf(item), fridgeType = FridgeType.SHARED),
            expiryStatuses = emptyMap(),
            selectedCategory = category.value,
            selectedOwnerId = owner.value,
            onCategoryFilterChange = { category.value = it },
            onOwnerFilterChange = { owner.value = it },
            onBarcodeDetected = {},
            search =
                FridgeSearch(
                    query.value,
                    { query.value = it },
                    if (query.value.isEmpty()) listOf(item) else emptyList()))
      }
    }
    val search = composeRule.onNodeWithTag(C.Tag.fridge_search)
    val clearQuery =
        composeRule.onNodeWithContentDescription(
            testApplication.getString(R.string.fridge_search_clear))
    clearQuery.assertDoesNotExist()
    search.performTextReplacement("missing")
    composeRule
        .onNodeWithTag(C.Tag.fridge_empty)
        .assertTextEquals(testApplication.getString(R.string.fridge_search_no_results))
    clearQuery.performClick()
    composeRule.runOnIdle {
      assertEquals("", query.value)
      assertEquals(ItemCategory.FRUITS, category.value)
      assertEquals("owner-1", owner.value)
    }

    search.performTextReplacement("missing")
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_clear_search_and_filters))
        .performClick()
    composeRule.runOnIdle {
      assertEquals("", query.value)
      assertEquals(null, category.value)
      assertEquals(null, owner.value)
    }
    composeRule.onNodeWithText("Apple").assertIsDisplayed()
  }

  @Test
  fun searchCanBeClearedAfterTheLastInventoryItemIsRemoved() {
    val milk = Item(id = "milk", name = "Milk", householdId = "household-1")
    val items = mutableStateOf(listOf(milk))
    val query = mutableStateOf("")
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState = FridgeUiState(items = items.value, fridgeType = FridgeType.PRIVATE),
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {},
            search = FridgeSearch(query.value, { query.value = it }, items.value))
      }
    }
    val search = composeRule.onNodeWithTag(C.Tag.fridge_search)
    search.performTextReplacement("milk")
    composeRule.runOnIdle { items.value = emptyList() }

    search.assertIsDisplayed()
    composeRule
        .onNodeWithTag(C.Tag.fridge_empty)
        .assertTextEquals(testApplication.getString(R.string.fridge_search_no_results))
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_clear_search_and_filters))
        .assertDoesNotExist()
    composeRule
        .onNodeWithContentDescription(testApplication.getString(R.string.fridge_search_clear))
        .performClick()

    search.assertDoesNotExist()
    composeRule
        .onNodeWithTag(C.Tag.fridge_empty)
        .assertTextEquals(testApplication.getString(R.string.fridge_empty))
  }

  @Test
  fun statusActionsAreAccessibleAndForwardTheCorrectLifecycleValue() {
    val changes = mutableListOf<ItemStatus>()
    composeRule.setContent {
      MaterialTheme {
        FridgeItem(
            item = Item(id = "milk", name = "Milk", householdId = "household-1"),
            statusEnabled = true,
            onStatusChange = { changes += it },
            expiryStatus = ExpiryStatus.NORMAL,
            ownership = ItemOwnership(com.android.sharemate.model.item.ItemSharing.PERSONAL),
        )
      }
    }
    openActions("milk")
    composeRule.onNodeWithContentDescription("Mark Milk as Eaten").assertIsEnabled().performClick()
    openActions("milk")
    composeRule
        .onNodeWithContentDescription("Mark Milk as Thrown away")
        .assertIsEnabled()
        .performClick()
    assertEquals(listOf(ItemStatus.EATEN, ItemStatus.DISCARDED), changes)
  }

  @Test
  fun activeScreenHidesHistoryAndDisablesActionsDuringLocalSubmission() {
    val item = Item(id = "milk", name = "Milk", householdId = "household-1")
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState =
                FridgeUiState(
                    items =
                        listOf(
                            item,
                            item.copy(id = "eaten", status = ItemStatus.EATEN),
                            item.copy(id = "discarded", status = ItemStatus.DISCARDED)),
                    pendingStatusIds = setOf(item.id),
                    fridgeType = FridgeType.SHARED),
            onStatusChange = { _, _ -> },
            onEditItem = {},
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    openActions(item.id)
    composeRule.onNodeWithTag(C.Tag.fridge_eaten_prefix + item.id).assertIsNotEnabled()
    composeRule.onNodeWithTag(C.Tag.fridge_discard_prefix + item.id).assertIsNotEnabled()
    composeRule.onNodeWithTag(C.Tag.fridge_edit_prefix + item.id).assertIsNotEnabled()
    listOf("eaten", "discarded").forEach {
      composeRule.onNodeWithTag(C.Tag.fridge_item_prefix + it).assertDoesNotExist()
    }
  }

  @Test
  @OptIn(ExperimentalCoroutinesApi::class)
  fun deleteConfirmationCancelsAndQueuesCorrectItemOfflineWithoutAffectingOtherActions() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    val repository = com.android.sharemate.model.item.FakeItemRepository()
    val milk = Item(id = "milk", name = "Milk", ownerId = USER_ID, householdId = HOUSEHOLD_ID)
    val bread = milk.copy(id = "bread", name = "Bread")
    repository.emitItems(listOf(milk, bread))
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.deleteConfirmation = confirmation
    val imageRepository =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
        }
    val viewModel =
        FridgeViewModel(
            repository,
            RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
            USER_ID,
            HOUSEHOLD_ID,
            FoodImageSelector(imageRepository),
            testBarcodeScanner(),
            testProductCatalogRepository(),
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
    val store = ViewModelStore().also { it.put("fridge", viewModel) }
    try {
      composeRule.setContent { MaterialTheme { FridgeScreen(viewModel) } }
      openActions("milk")
      composeRule.onNodeWithContentDescription("Delete Milk").performClick()
      composeRule.onNodeWithTag(C.Tag.fridge_remove_dialog).assertIsDisplayed()
      val prompt = "Permanently delete Milk from the fridge? This cannot be undone."
      composeRule.onNodeWithText(prompt).assertIsDisplayed()
      composeRule.onNodeWithTag(C.Tag.fridge_cancel_remove).performClick()
      composeRule.onNodeWithTag(C.Tag.fridge_remove_dialog).assertDoesNotExist()
      composeRule.runOnIdle { assertEquals(emptyList<String>(), repository.deletedItemIds) }
      openActions("milk")
      composeRule.onNodeWithContentDescription("Delete Milk").performClick()
      composeRule.onNodeWithTag(C.Tag.fridge_confirm_remove).performClick()
      composeRule.onNodeWithTag(C.Tag.fridge_remove_dialog).assertDoesNotExist()
      composeRule.onNodeWithTag(C.Tag.fridge_item_prefix + milk.id).assertDoesNotExist()
      composeRule.onNodeWithText("Bread").assertIsDisplayed()
      assertEquals(listOf(milk.id), repository.queuedDeletionIds)
      assertEquals(false, confirmation.isCompleted)
      openActions(bread.id)
      composeRule.onNodeWithTag(C.Tag.fridge_edit_prefix + bread.id).performClick()
      assertEquals(bread.id, viewModel.uiState.value.editingItemId)
      composeRule.runOnUiThread { viewModel.dismissAddItemDialog() }
      openActions(bread.id)
      composeRule.onNodeWithTag(C.Tag.fridge_eaten_prefix + bread.id).performClick()
      composeRule.onNodeWithTag(C.Tag.fridge_item_prefix + bread.id).assertDoesNotExist()
      assertEquals(listOf(bread.id to ItemStatus.EATEN), repository.statusChanges)
    } finally {
      store.clear()
      Dispatchers.resetMain()
    }
  }

  @Test
  fun removalSyncErrorRetainsIdentityAndStartsEightSecondTimeoutAfterDialogCloses() {
    val error = FridgeRemovalSyncError("Milk")
    val state =
        mutableStateOf(
            FridgeUiState(
                removalSyncError = error,
                pendingRemovalItem =
                    Item(id = "bread", name = "Bread", householdId = "household-1"),
                fridgeType = FridgeType.SHARED))
    val dismissed = mutableListOf<FridgeRemovalSyncError>()
    composeRule.mainClock.autoAdvance = false
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState = state.value,
            onDismissRemovalSyncError = { dismissed += it },
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    composeRule.mainClock.advanceTimeBy(9_000)
    composeRule.runOnIdle {
      assertEquals(emptyList<FridgeRemovalSyncError>(), dismissed)
      state.value = state.value.copy(pendingRemovalItem = null)
    }
    composeRule.mainClock.advanceTimeBy(100)
    composeRule.waitForIdle()
    composeRule.onNodeWithTag(C.Tag.fridge_removal_sync_error).assertIsDisplayed()
    val message = "Deletion of Milk could not sync. The item may reappear."
    composeRule.onNodeWithText(message).assertIsDisplayed()
    composeRule.mainClock.advanceTimeBy(7_800)
    composeRule.runOnIdle { assertEquals(emptyList<FridgeRemovalSyncError>(), dismissed) }
    composeRule.mainClock.advanceTimeBy(200)
    composeRule.runOnIdle { assertEquals(listOf(error), dismissed) }
  }

  @Test
  fun everyRefusalReasonShowsItsOwnMessage() {
    val notices =
        RefusalReason.values().map {
          FridgeRefusalNotice(
              it, listOf(RefusedItem("milk", "Milk"), RefusedItem("bread", "Bread")))
        }
    composeRule.mainClock.autoAdvance = false
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState = FridgeUiState(refusalNotices = notices, fridgeType = FridgeType.SHARED),
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    composeRule.mainClock.advanceTimeBy(100)

    composeRule.onAllNodesWithTag(C.Tag.fridge_refusal_notice).assertCountEquals(notices.size)
    notices.forEach {
      composeRule
          .onNodeWithText(
              testApplication.getString(it.reason.messageRes, "Milk, Bread"),
              useUnmergedTree = true)
          .assertIsDisplayed()
    }
  }

  @Test
  fun editAndCreationRefusalsAreShownTogetherAndDismissedIndependently() {
    val edit =
        FridgeRefusalNotice(RefusalReason.EDIT_NOT_SYNCED, listOf(RefusedItem("cheese", "Cheese")))
    val creation = FridgeCreationSyncError("Bread, Eggs")
    val dismissedEdits = mutableListOf<FridgeRefusalNotice>()
    val dismissedCreations = mutableListOf<FridgeCreationSyncError>()
    composeRule.mainClock.autoAdvance = false
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState =
                FridgeUiState(
                    refusalNotices = listOf(edit),
                    creationSyncError = creation,
                    fridgeType = FridgeType.SHARED),
            onDismissRefusalNotice = { dismissedEdits += it },
            onDismissCreationSyncError = { dismissedCreations += it },
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    composeRule.mainClock.advanceTimeBy(100)
    composeRule
        .onNodeWithTag(C.Tag.fridge_refusal_notice)
        .assertTextEquals(testApplication.getString(R.string.fridge_edit_sync_failed, "Cheese"))
    composeRule
        .onNodeWithTag(C.Tag.fridge_creation_sync_error)
        .assertTextEquals(testApplication.getString(R.string.fridge_add_sync_failed, "Bread, Eggs"))

    composeRule.mainClock.advanceTimeBy(9_000)

    composeRule.runOnIdle {
      assertEquals(listOf(edit), dismissedEdits)
      assertEquals(listOf(creation), dismissedCreations)
    }
  }

  @Test
  fun eachItemExposesAnAccessibleRemoveActionForItsOwnId() {
    val requests = mutableListOf<String>()
    val items =
        listOf(
            Item(id = "milk", name = "Milk", householdId = "household-1"),
            Item(id = "bread", name = "Bread", householdId = "household-1"))
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState = FridgeUiState(items = items, fridgeType = FridgeType.SHARED),
            onRemoveItem = { requests += it },
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }

    composeRule.onNodeWithText("Milk").assertIsDisplayed()
    composeRule.onNodeWithText("Bread").assertIsDisplayed()
    openActions("milk")
    composeRule
        .onNodeWithContentDescription("Delete Milk")
        .assertIsDisplayed()
        .assertIsEnabled()
        .performClick()
    openActions("bread")
    composeRule
        .onNodeWithContentDescription("Delete Bread")
        .assertIsDisplayed()
        .assertIsEnabled()
        .performClick()
    composeRule.runOnIdle { assertEquals(listOf("milk", "bread"), requests) }
    composeRule.onNodeWithTag(C.Tag.fridge_empty).assertDoesNotExist()
  }

  @Test
  fun removeActionIsDisabledWithoutRuntimeWiring() {
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState =
                FridgeUiState(
                    items = listOf(Item(id = "milk", name = "Milk", householdId = "household-1")),
                    fridgeType = FridgeType.SHARED),
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    openActions("milk")
    composeRule.onNodeWithContentDescription("Delete Milk").assertIsDisplayed().assertIsNotEnabled()
  }

  @Test
  fun removalActionsAreDisabledWhileDeletionIsPending() {
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState =
                FridgeUiState(
                    items = listOf(Item(id = "milk", name = "Milk", householdId = "household-1")),
                    isDeleting = true,
                    fridgeType = FridgeType.SHARED),
            onRemoveItem = {},
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    openActions("milk")
    composeRule.onNodeWithContentDescription("Delete Milk").assertIsNotEnabled()
    composeRule.onNodeWithTag(C.Tag.fridge_remove_dialog).assertDoesNotExist()
  }

  @Test
  fun defaultScreenShowsInventoryAndDisabledCategoryControls() {
    composeRule.setContent {
      MaterialTheme {
        FridgeScreen(
            uiState = FridgeUiState(fridgeType = FridgeType.SHARED),
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }

    composeRule.onNodeWithTag(C.Tag.fridge_title).assertIsDisplayed()
    composeRule.onNodeWithTag(C.Tag.fridge_empty).assertIsDisplayed()
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_category_all))
        .assertIsDisplayed()
    composeRule
        .onNodeWithTag(C.Tag.fridge_filter_category_all)
        .assertIsSelected()
        .assertIsNotEnabled()
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_sort))
        .assertIsDisplayed()
        .assertIsNotEnabled()
    // Items are added from the bottom bar "+", not from the fridge screen (#635).
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_add_item))
        .assertDoesNotExist()
  }

  @Test
  fun sortAndFilterControlsUpdateViewModel() {
    val repository =
        FakeItemRepository(
            listOf(
                Item(
                    id = "milk",
                    name = "Milk",
                    category = ItemCategory.DAIRY,
                    ownerId = "owner-1",
                    householdId = "household-1"),
                Item(
                    id = "bread",
                    name = "Bread",
                    category = ItemCategory.PANTRY,
                    ownerId = "owner-2",
                    householdId = "household-1")))
    val imageRepository =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
        }
    val viewModel =
        FridgeViewModel(
            repository,
            RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
            USER_ID,
            HOUSEHOLD_ID,
            FoodImageSelector(imageRepository),
            testBarcodeScanner(),
            testProductCatalogRepository(),
            pseudoRepository = FakePseudoRepository(mapOf("owner-1" to "Alice")),
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(mapOf("owner-1" to "Alice")),
            currentUserDisplayName = null,
        )

    composeRule.setContent { MaterialTheme { FridgeScreen(viewModel) } }
    composeRule.waitForIdle()

    openSort(R.string.fridge_sort_expiration_date)
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_sort_expiration_date))
        .assertIsSelected()
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_sort_name))
        .assertIsNotSelected()
        .performClick()
    assertEquals(FridgeSortOrder.NAME, viewModel.sortOrder.value)
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_sort_expiration_date))
        .assertDoesNotExist()

    composeRule
        .onNodeWithTag(C.Tag.fridgeFilterCategory(ItemCategory.DAIRY))
        .performScrollTo()
        .performClick()
    assertEquals(ItemCategory.DAIRY, viewModel.selectedCategory.value)

    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_owner_filter_all))
        .performClick()
    composeRule.onNodeWithText("Alice").assertExists()
    composeRule.onNodeWithText("Unknown member (15321b2a)").assertExists()
    composeRule.onNodeWithText("owner-1").assertDoesNotExist()
    composeRule.onNodeWithTag(C.Tag.fridgeFilterOwner("owner-1")).performClick()
    assertEquals("owner-1", viewModel.selectedOwnerId.value)
    composeRule.onNodeWithContentDescription("Owner: Alice").performClick()
    composeRule.onNodeWithTag(C.Tag.fridge_filter_owner_all).performClick()
    assertEquals(null, viewModel.selectedOwnerId.value)
    assertEquals(ItemCategory.DAIRY, viewModel.selectedCategory.value)

    openSort(R.string.fridge_sort_name)
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_sort_name))
        .assertIsSelected()
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_sort_expiration_date))
        .assertIsNotSelected()
        .performClick()
    assertEquals(FridgeSortOrder.EXPIRATION_DATE, viewModel.sortOrder.value)
  }

  @Test
  fun unknownOwnersWithCollidingCodesRemainDistinctAndFilterById() {
    val first = "unknown-100013"
    val second = "unknown-20928"
    val repository =
        FakeItemRepository(
            listOf(
                Item(id = "milk", name = "Milk", ownerId = first, householdId = HOUSEHOLD_ID),
                Item(id = "bread", name = "Bread", ownerId = second, householdId = HOUSEHOLD_ID)))
    val imageRepository =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
        }
    val viewModel =
        FridgeViewModel(
            repository,
            RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
            USER_ID,
            HOUSEHOLD_ID,
            FoodImageSelector(imageRepository),
            testBarcodeScanner(),
            testProductCatalogRepository(),
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
    composeRule.setContent { MaterialTheme { FridgeScreen(viewModel) } }
    composeRule.waitForIdle()

    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_owner_filter_all))
        .performClick()
    composeRule.onNodeWithText("Unknown member (97dcd513-1)").assertExists()
    composeRule.onNodeWithText("Unknown member (97dcd513-2)").assertExists()
    composeRule.onNodeWithText(first).assertDoesNotExist()
    composeRule.onNodeWithText(second).assertDoesNotExist()
    composeRule.onNodeWithTag(C.Tag.fridgeFilterOwner(first)).performClick()
    assertEquals(first, viewModel.selectedOwnerId.value)
    composeRule.onNodeWithText("Milk").assertExists()
    composeRule.onNodeWithText("Bread").assertDoesNotExist()
    composeRule.onNodeWithText("Owner: Unknown member (97dcd513-1)").assertExists().performClick()
    composeRule.onNodeWithTag(C.Tag.fridgeFilterOwner(second)).performClick()
    assertEquals(second, viewModel.selectedOwnerId.value)
    composeRule.onNodeWithText("Bread").assertExists()
    composeRule.onNodeWithText("Milk").assertDoesNotExist()
    composeRule.onNodeWithText("Owner: Unknown member (97dcd513-2)").assertExists()
  }

  @Test
  fun ownerFallbackCodesAreDistinctAndStableForShortAndCollidingIds() {
    val ids = listOf("a", "b", "unknown-20928", "unknown-100013")
    val codes = ownerFallbackCodes(ids)

    assertEquals(ids.size, codes.values.toSet().size)
    assertEquals(codes, ownerFallbackCodes(ids.reversed()))
    assertEquals("ca978112", codes["a"])
    assertEquals("3e23e816", codes["b"])
    assertEquals("97dcd513-1", codes["unknown-100013"])
    assertEquals("97dcd513-2", codes["unknown-20928"])
  }

  @Test
  fun categoryChipRemainsUniqueWhenItemLabelsMatch() {
    val repository =
        FakeItemRepository(
            listOf(
                Item(
                    id = "apple",
                    name = "Apple",
                    category = ItemCategory.FRUITS,
                    householdId = "household-1"),
                Item(
                    id = "banana",
                    name = "Banana",
                    category = ItemCategory.FRUITS,
                    householdId = "household-1"),
                Item(
                    id = "carrot",
                    name = "Carrot",
                    category = ItemCategory.VEGETABLES,
                    householdId = "household-1")))
    val imageRepository =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
        }
    val viewModel =
        FridgeViewModel(
            repository,
            RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
            USER_ID,
            HOUSEHOLD_ID,
            FoodImageSelector(imageRepository),
            testBarcodeScanner(),
            testProductCatalogRepository(),
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
    composeRule.setContent { MaterialTheme { FridgeScreen(viewModel) } }

    for ((category, label) in
        listOf(ItemCategory.FRUITS to "Fruits", ItemCategory.VEGETABLES to "Vegetables")) {
      composeRule
          .onNodeWithTag(C.Tag.fridgeFilterCategory(category))
          .performScrollTo()
          .performClick()
      composeRule.onAllNodesWithText("Category: $label").assertCountEquals(0)
      composeRule.onNodeWithTag(C.Tag.fridgeFilterCategory(category)).assertIsSelected()
      composeRule.onAllNodesWithText(label).assertCountEquals(1)
      composeRule.onNodeWithTag(C.Tag.fridge_filter_category_all).performScrollTo().performClick()
      composeRule.onNodeWithTag(C.Tag.fridgeFilterCategory(category)).assertIsNotSelected()
      composeRule.onNodeWithTag(C.Tag.fridge_filter_category_all).assertIsSelected()
      assertEquals(null, viewModel.selectedCategory.value)
    }
  }

  @Test
  fun everyCategoryHasAChipInTheFixedOrderEvenWhenNoItemUsesIt() {
    val selectedCategory = mutableStateOf<ItemCategory?>(null)
    val categories = ItemCategory.entries
    composeRule.setContent {
      MaterialTheme {
        // One item without a category and no categories passed: the chips are the whole fixed
        // list, as in the Figma.
        FridgeScreen(
            uiState =
                FridgeUiState(
                    fridgeType = FridgeType.SHARED,
                    items = listOf(Item(id = "plain", name = "Plain", householdId = "home"))),
            sortOrder = FridgeSortOrder.NAME,
            selectedCategory = selectedCategory.value,
            onSortOrderChange = {},
            onCategoryFilterChange = { selectedCategory.value = it },
            onOwnerFilterChange = {},
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    composeRule.onNodeWithTag(C.Tag.fridge_filter_category_all).assertIsSelected()
    val lefts =
        categories.map {
          composeRule.onNodeWithTag(C.Tag.fridgeFilterCategory(it)).getUnclippedBoundsInRoot().left
        }
    assertEquals(lefts.sortedBy { it.value }, lefts)
    composeRule
        .onNodeWithTag(C.Tag.fridgeFilterCategory(categories.last()))
        .performScrollTo()
        .assertIsDisplayed()
        .performClick()
        .assertIsSelected()
    assertEquals(categories.last(), selectedCategory.value)
    composeRule.onNodeWithTag(C.Tag.fridge_filter_category_all).performScrollTo().performClick()
    assertEquals(null, selectedCategory.value)
    composeRule.onNodeWithTag(C.Tag.fridge_filter_category_all).assertIsSelected()
  }

  @Test
  fun compactControlsStayInPlaceWithoutAddButton() {
    val fridgeType = mutableStateOf(FridgeType.PRIVATE)
    val sortOrder = mutableStateOf(FridgeSortOrder.NAME)
    val sharedHouseholdName = "The roommates of a very long household"
    composeRule.setContent {
      ShareMateTheme {
        FridgeScreen(
            modifier = androidx.compose.ui.Modifier.width(210.dp),
            uiState = FridgeUiState(fridgeType = fridgeType.value),
            householdName =
                if (fridgeType.value == FridgeType.SHARED) sharedHouseholdName else "Home",
            sortOrder = sortOrder.value,
            owners = listOf(OwnerOption("owner-1", "Alice")),
            onSortOrderChange = { sortOrder.value = it },
            onOwnerFilterChange = {},
            expiryStatuses = emptyMap(),
            onBarcodeDetected = {})
      }
    }
    val sort =
        composeRule.onNodeWithText(
            testApplication.getString(
                R.string.fridge_sort_selected,
                testApplication.getString(R.string.fridge_sort_name)))
    val privateTop = sort.assertIsDisplayed().getUnclippedBoundsInRoot().top
    composeRule.runOnIdle { fridgeType.value = FridgeType.SHARED }
    composeRule.onNodeWithTag(C.Tag.fridge_type).assertTextEquals("Shared · $sharedHouseholdName")
    assertEquals(privateTop, sort.getUnclippedBoundsInRoot().top)
    val owners = composeRule.onNodeWithContentDescription("All owners").assertIsDisplayed()
    assertEquals(privateTop, owners.getUnclippedBoundsInRoot().top)
    openSort(R.string.fridge_sort_name)
    composeRule.onNodeWithText("Expiry date").performClick()
    assertEquals(privateTop, owners.getUnclippedBoundsInRoot().top)
    composeRule
        .onNodeWithText(testApplication.getString(R.string.fridge_add_item))
        .assertDoesNotExist()
  }

  @Test
  fun narrowSharedFridgeKeepsProductActionsAccessible() {
    val item = itemExpiringIn(2).copy(name = "Fresh carrots from the organic vegetable box")
    composeRule.setContent {
      ShareMateTheme {
        FridgeScreen(
            modifier = androidx.compose.ui.Modifier.width(250.dp),
            uiState = FridgeUiState(items = listOf(item), fridgeType = FridgeType.SHARED),
            expiryStatuses = mapOf(item.id to ExpiryStatus.SOON),
            onEditItem = {},
            onBarcodeDetected = {})
      }
    }
    composeRule.onNodeWithText("Expires soon").assertIsDisplayed()
    composeRule.onNodeWithTag(C.Tag.fridge_sharing_badge_prefix + item.id).assertIsDisplayed()
    composeRule.onNodeWithTag(C.Tag.fridgeItemActions(item.id)).assertIsDisplayed().performClick()
    composeRule
        .onNodeWithTag(C.Tag.fridge_edit_prefix + item.id)
        .assertIsDisplayed()
        .assertIsEnabled()
  }

  @Test
  fun highlightsExpiredAndSoonToExpireItems() {
    composeRule.setContent {
      MaterialTheme {
        Column {
          FridgeItem(
              item = itemExpiringIn(-1),
              modifier = androidx.compose.ui.Modifier.width(320.dp),
              expiryStatus = ExpiryStatus.EXPIRED,
              ownership = ItemOwnership(com.android.sharemate.model.item.ItemSharing.PERSONAL),
          )
          FridgeItem(
              item = itemExpiringIn(3).copy(id = "soon"),
              modifier = androidx.compose.ui.Modifier.width(320.dp),
              expiryStatus = ExpiryStatus.SOON,
              ownership = ItemOwnership(com.android.sharemate.model.item.ItemSharing.PERSONAL),
          )
        }
      }
    }

    composeRule.onNodeWithContentDescription("Expired:", substring = true).assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Expires soon:", substring = true).assertIsDisplayed()
  }

  @Test
  fun doesNotHighlightAnItemWhoseStatusIsNormal() {
    composeRule.setContent {
      MaterialTheme {
        FridgeItem(
            item = itemExpiringIn(4),
            modifier = androidx.compose.ui.Modifier.width(320.dp),
            expiryStatus = ExpiryStatus.NORMAL,
            ownership = ItemOwnership(com.android.sharemate.model.item.ItemSharing.PERSONAL),
        )
      }
    }

    composeRule.onNodeWithText("Exp.: ", substring = true).assertIsDisplayed()
    composeRule.onNodeWithContentDescription("Expires soon:", substring = true).assertDoesNotExist()
  }

  @Test
  fun expirationCardKeepsUtcDayInWesternTimeZone() {
    val originalZone = java.util.TimeZone.getDefault()
    try {
      java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Pacific/Honolulu"))
      val expiration = ExpirationDates.toDate(LocalDate.now().plusDays(4))
      composeRule.setContent {
        MaterialTheme {
          FridgeItem(
              item =
                  Item(
                      id = "utc-item",
                      name = "Milk",
                      expirationDate = expiration,
                      householdId = "household-1"),
              modifier = androidx.compose.ui.Modifier.width(320.dp),
              expiryStatus = ExpiryStatus.NORMAL,
              ownership = ItemOwnership(com.android.sharemate.model.item.ItemSharing.PERSONAL),
          )
        }
      }
      composeRule
          .onNodeWithText("Exp.: ${ExpirationDates.formatCompact(expiration)}")
          .assertIsDisplayed()
      composeRule
          .onNodeWithContentDescription("Expires soon:", substring = true)
          .assertDoesNotExist()
      composeRule.onNodeWithContentDescription("Expired:", substring = true).assertDoesNotExist()
    } finally {
      java.util.TimeZone.setDefault(originalZone)
    }
  }

  private fun openSort(currentOption: Int) {
    val context = testApplication
    composeRule
        .onNodeWithText(
            context.getString(R.string.fridge_sort_selected, context.getString(currentOption)))
        .performClick()
  }

  private fun openActions(id: String) {
    composeRule.onNodeWithTag(C.Tag.fridgeItemActions(id)).performClick()
  }

  private fun itemExpiringIn(days: Long) =
      Item(
          id = "milk",
          name = "Milk",
          expirationDate = ExpirationDates.toDate(LocalDate.now().plusDays(days)),
          householdId = "household-1")

  private class FakeItemRepository(items: List<Item>) : ItemRepository {
    override suspend fun readItemFromServer(itemId: String): ItemServerRead = error("Not used")

    private val sharedItems = MutableStateFlow(items)

    override suspend fun getFridgeItemsFromServer(householdId: String, userId: String): List<Item> =
        error("Server inventory reads are not used in this test")

    override fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>> = sharedItems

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

    override fun setItemStatus(itemId: String, status: ItemStatus): ItemWrite =
        error("Not used in this test")

    override fun deleteItemQueued(itemId: String): ItemWrite = error("Not used in this test")

    override fun addItem(item: Item): ItemAdd = error("Not used in this test.")
  }

  private companion object {
    const val USER_ID = "user-1"
    const val HOUSEHOLD_ID = "household-1"
  }
}
