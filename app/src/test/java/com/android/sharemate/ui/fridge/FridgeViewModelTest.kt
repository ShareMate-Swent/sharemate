// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import coil.request.ImageRequest
import com.android.sharemate.model.barcode.BarcodeScanResult
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.catalog.CategorySuggester
import com.android.sharemate.model.catalog.FoodCatalog
import com.android.sharemate.model.chat.ChatRepository
import com.android.sharemate.model.chat.Message
import com.android.sharemate.model.chat.MessageType
import com.android.sharemate.model.chat.PendingFridgeActivity
import com.android.sharemate.model.chat.PendingFridgeActivityStore
import com.android.sharemate.model.chat.QueuedChatMessage
import com.android.sharemate.model.chat.TransientActivityException
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImage
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelection
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.image.FoodImageTimeouts.IMAGE_LOOKUP_MAX_ATTEMPTS
import com.android.sharemate.model.image.FoodImageTimeouts.IMAGE_LOOKUP_RETRY_DELAY_MS
import com.android.sharemate.model.image.FoodImageTimeouts.IMAGE_LOOKUP_TIMEOUT_MS
import com.android.sharemate.model.image.FridgeImageCacheSession
import com.android.sharemate.model.incident.IncidentPhotoReference
import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.ExpiryStatus
import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.FieldEdit
import com.android.sharemate.model.item.FridgeAccessDeniedException
import com.android.sharemate.model.item.FridgeSyncSnapshot
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemCategory
import com.android.sharemate.model.item.ItemEdit
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemImageOrigin
import com.android.sharemate.model.item.ItemImageUpdateResult
import com.android.sharemate.model.item.ItemQuantity
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusalReason
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.product.ProductDetails
import com.android.sharemate.model.product.ProductLookupResult
import com.android.sharemate.model.product.ProductLookupResult.Failure
import com.android.sharemate.model.product.ProductLookupResult.Found
import com.android.sharemate.model.product.ProductLookupResult.Reason
import com.android.sharemate.model.text.limitedTo
import com.android.sharemate.model.user.ExpirationPreferences
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.ExpirationPreferencesRepository
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import com.android.sharemate.model.user.FakePseudoRepository
import com.android.sharemate.model.user.PseudoRepository
import com.android.sharemate.notifications.expiration.ExpirationSummary
import com.android.sharemate.ui.SYNC_INDICATOR_DELAY_MS
import com.android.sharemate.ui.navigation.AddItemMethod
import java.io.IOException
import java.time.LocalDate
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FridgeViewModelTest {
  private val repository = FakeItemRepository()
  private val chatRepository = RecordingChatRepository()
  private val pendingActivityStore = FakePendingFridgeActivityStore()
  private val imageRepository = FakeFoodImageRepository()
  private val imageSelector = FoodImageSelector(imageRepository)
  private val barcodeScanner = FakeBarcodeScanner()
  private val viewModelStore = ViewModelStore()
  private val expiryCatalog =
      FoodCatalog.fromJson(
          """
          {"foods":[
            {"ingredientKey":"salmon","aliases":["saumon","fish"],"shelfLifeDays":1},
            {"ingredientKey":"cod","aliases":["fish"],"shelfLifeDays":1},
            {"ingredientKey":"bread","searchName":"bread"}
          ]}
          """
              .trimIndent())
  private var catalogResult: ProductLookupResult = ProductLookupResult.NotFound
  private val lookedUpBarcodes = mutableListOf<String>()
  private val productCatalogRepository =
      object : ProductCatalogRepository {
        override suspend fun lookupByBarcode(barcode: String): ProductLookupResult {
          lookedUpBarcodes += barcode
          return catalogResult
        }
      }

  @Before
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher())
    pendingActivityStore.clear()
  }

  @After
  fun tearDown() {
    viewModelStore.clear()
    Dispatchers.resetMain()
  }

  // Shared, so they stay visible whoever owns them, as the repository returns them to any member.
  private val milk =
      Item(id = "milk", name = "Milk", householdId = "test-household", sharing = ItemSharing.SHARED)
  private val bread =
      Item(
          id = "bread",
          name = "Bread",
          householdId = "test-household",
          sharing = ItemSharing.SHARED)
  private val pendingMilkEaten =
      PendingFridgeActivity(
          id = "milk:EATEN",
          householdId = "test-household",
          userId = "test-user",
          type = MessageType.EATEN,
          itemName = "Milk",
      )

  @Test
  fun syncSnapshotDrivesPendingBadgeAndConfirmationClearsIt() = runTest {
    val vm = viewModel()
    vm.pendingItemIndicators.observe(milk.id)
    repository.emitItems(listOf(milk))
    repository.emitSync(emptyList(), setOf(milk.id))
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
    runCurrent()
    assertEquals(setOf(milk.id), vm.pendingItemIndicators.visibleIds.value)

    repository.emitSync(listOf(milk))
    runCurrent()
    assertTrue(vm.pendingItemIndicators.visibleIds.value.isEmpty())
  }

  @Test
  fun syncListenerFailureClearsStalePendingBadge() = runTest {
    val fail = CompletableDeferred<Unit>()
    val syncItems =
        object : ItemRepository by repository {
          override fun observeFridgeSync(
              householdId: String,
              userId: String
          ): Flow<FridgeSyncSnapshot> = flow {
            emit(FridgeSyncSnapshot(emptyList(), setOf(milk.id)))
            fail.await()
            throw IOException("Listener failed")
          }
        }
    val vm = viewModel(items = syncItems)
    vm.pendingItemIndicators.observe(milk.id)
    runCurrent()
    advanceTimeBy(SYNC_INDICATOR_DELAY_MS)
    runCurrent()
    assertEquals(setOf(milk.id), vm.pendingItemIndicators.visibleIds.value)

    fail.complete(Unit)
    runCurrent()
    assertTrue(vm.pendingItemIndicators.visibleIds.value.isEmpty())
  }

  @Test
  fun activeViewExcludesHistoryAndPreservesSortingAndCombinedFilters() = runTest {
    val vm = viewModel()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.visibleItems.collect() }
    val active = milk.copy(ownerId = "other-member", category = ItemCategory.DAIRY)
    val history =
        listOf(
            active.copy(id = "eaten", status = ItemStatus.EATEN),
            active.copy(id = "discarded", status = ItemStatus.DISCARDED))
    repository.emitItems(history + bread.copy(category = ItemCategory.PANTRY) + active)
    vm.setSortOrder(FridgeSortOrder.NAME)
    runCurrent()
    assertEquals(listOf(bread.id, milk.id), vm.visibleItems.value.map { it.id })
    vm.setCategoryFilter(ItemCategory.DAIRY)
    vm.setOwnerFilter("other-member")
    runCurrent()
    assertEquals(listOf(active), vm.visibleItems.value)
    assertEquals(4, vm.uiState.value.items.size)
  }

  @Test
  fun displayStateKeepsVisibleItemsInSyncAfterPartialRemoval() = runTest {
    val viewModel = viewModel()
    val states = mutableListOf<FridgeScreenState>()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      viewModel.screenState.collect { states += it }
    }
    repository.emitItems(listOf(milk, bread))
    runCurrent()
    assertEquals(listOf(milk, bread), states.last().visibleItems)

    repository.emitItems(listOf(bread))
    runCurrent()

    assertEquals(listOf(bread), states.last().visibleItems)
    assertTrue(states.all { it.visibleItems == it.uiState.items })
  }

  @Test
  fun offlineStatusActionsPreserveDocumentsAndReleaseOnlyLocalLocks() = runTest {
    repository.emitItems(listOf(milk.copy(ownerId = "other-member"), bread))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel()
    runCurrent()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    vm.setItemStatus(milk.id, ItemStatus.DISCARDED)
    assertEquals(setOf(milk.id), vm.uiState.value.pendingStatusIds)
    vm.openEditItemDialog(milk.id)
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    runCurrent()
    assertTrue(vm.uiState.value.pendingStatusIds.isEmpty())
    assertFalse(repository.statusConfirmation!!.isCompleted)
    vm.setItemStatus(bread.id, ItemStatus.DISCARDED)
    runCurrent()
    assertEquals(
        listOf(milk.id to ItemStatus.EATEN, bread.id to ItemStatus.DISCARDED),
        repository.statusChanges)
    assertEquals(
        listOf(
            milk.copy(ownerId = "other-member", status = ItemStatus.EATEN),
            bread.copy(status = ItemStatus.DISCARDED)),
        vm.uiState.value.items)
    assertTrue(repository.deletedItemIds.isEmpty())
    assertTrue(repository.edits.isEmpty())
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
  }

  @Test
  fun statusFailuresAndCancellationPreserveItemsAndAllowRetry() = runTest {
    for (failure in listOf(IOException("Failed"), CancellationException("Cancelled"))) {
      for (throws in listOf(false, true)) {
        repository.emitItems(listOf(milk))
        repository.statusFailure = if (throws) null else failure
        repository.statusException = if (throws) failure else null
        val vm = viewModel()
        runCurrent()
        vm.setItemStatus(milk.id, ItemStatus.EATEN)
        runCurrent()
        assertEquals(listOf(milk), vm.uiState.value.items)
        assertTrue(vm.uiState.value.pendingStatusIds.isEmpty())
        assertEquals(failure !is CancellationException, vm.uiState.value.statusError != null)
        vm.uiState.value.statusError?.let { vm.dismissStatusError(it) }
        repository.statusFailure = null
        repository.statusException = null
        vm.setItemStatus(milk.id, ItemStatus.EATEN)
        runCurrent()
        assertEquals(ItemStatus.EATEN, vm.uiState.value.items.single().status)
      }
    }
  }

  @Test
  fun sharedItemActivityIsPostedOnlyAfterStatusConfirmation() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    assertTrue(chatRepository.activities.isEmpty())

    repository.statusConfirmation!!.complete(Result.success(Unit))
    runCurrent()
    assertEquals(
        listOf(
            RecordingChatRepository.Activity(
                "test-household", "test-user", "Ann", MessageType.EATEN, milk.name, "milk:EATEN")),
        chatRepository.activities)
  }

  @Test
  fun cancelledStatusActionLeavesNoPendingActivity() = runTest {
    repository.emitItems(listOf(milk))
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    repository.emitItems(listOf(milk.copy(status = ItemStatus.DISCARDED)))
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun rejectedStatusWriteLeavesNoPendingActivity() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusFailure = IOException("Rejected")
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun itemRemovedBeforeStatusConfirmationClearsPendingActivity() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(emptyList())
    runCurrent()
    repository.statusConfirmation!!.complete(Result.success(Unit))
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun unknownReplayTypeIsRemovedWithoutSendingActivity() = runTest {
    pendingActivityStore.save(
        PendingFridgeActivity(
            id = "milk:TEXT",
            householdId = "test-household",
            userId = "test-user",
            type = MessageType.TEXT,
            itemName = milk.name,
        ))
    repository.emitItems(listOf(milk))

    viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun sameNameItemsUseDistinctReplayActivities() = runTest {
    val secondMilk = milk.copy(id = "milk-friday", name = milk.name, status = ItemStatus.ACTIVE)
    pendingActivityStore.save(
        PendingFridgeActivity(
            id = "milk:EATEN",
            householdId = "test-household",
            userId = "test-user",
            type = MessageType.EATEN,
            itemName = milk.name,
        ))
    pendingActivityStore.save(
        PendingFridgeActivity(
            id = "milk-friday:EATEN",
            householdId = "test-household",
            userId = "test-user",
            type = MessageType.EATEN,
            itemName = milk.name,
        ))
    repository.emitItems(
        listOf(milk.copy(status = ItemStatus.EATEN), secondMilk.copy(status = ItemStatus.EATEN)))
    viewModel()
    runCurrent()
    runCurrent()

    assertEquals(
        listOf(
            RecordingChatRepository.Activity(
                "test-household", "test-user", "Ann", MessageType.EATEN, milk.name, "milk:EATEN"),
            RecordingChatRepository.Activity(
                "test-household",
                "test-user",
                "Ann",
                MessageType.EATEN,
                milk.name,
                "milk-friday:EATEN")),
        chatRepository.activities)
  }

  @Test
  fun offlineActivityIsPersistedAndReplayedAfterViewModelRestart() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    assertEquals(
        listOf(
            PendingFridgeActivity(
                id = "milk:EATEN",
                householdId = "test-household",
                userId = "test-user",
                type = MessageType.EATEN,
                itemName = milk.name)),
        pendingActivityStore.list("test-household", "test-user"))

    viewModelStore.clear()
    repository.emitItems(listOf(milk.copy(status = ItemStatus.EATEN)))
    viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    assertEquals(
        listOf(
            RecordingChatRepository.Activity(
                "test-household", "test-user", "Ann", MessageType.EATEN, milk.name, "milk:EATEN")),
        chatRepository.activities)
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun staleReplayWithoutMatchingItemIsRemoved() = runTest {
    pendingActivityStore.save(
        PendingFridgeActivity(
            id = "missing:EATEN",
            householdId = "test-household",
            userId = "test-user",
            type = MessageType.EATEN,
            itemName = "Missing",
        ))
    repository.emitItems(listOf(milk))

    viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun staleReplayWithWrongStatusOrSharingIsRemoved() = runTest {
    pendingActivityStore.save(
        PendingFridgeActivity(
            id = "milk:EATEN",
            householdId = "test-household",
            userId = "test-user",
            type = MessageType.EATEN,
            itemName = milk.name,
        ))
    repository.emitItems(listOf(milk.copy(status = ItemStatus.DISCARDED)))

    viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
    assertTrue(chatRepository.activities.isEmpty())

    pendingActivityStore.save(
        PendingFridgeActivity(
            id = "milk:EATEN",
            householdId = "test-household",
            userId = "test-user",
            type = MessageType.EATEN,
            itemName = milk.name,
        ))
    repository.emitItems(
        listOf(milk.copy(status = ItemStatus.EATEN, sharing = ItemSharing.PERSONAL)))
    viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun pendingStoreFailuresDoNotFailStatusOrViewModelInitialization() = runTest {
    pendingActivityStore.listFailure = IOException("Cannot load")
    repository.emitItems(listOf(milk))
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    pendingActivityStore.saveFailure = IOException("Cannot save")
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    assertEquals(ItemStatus.EATEN, vm.uiState.value.items.single().status)
    assertTrue(vm.uiState.value.statusError == null)
  }

  @Test
  fun confirmationWithDifferentStatusClearsPendingActivity() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(listOf(milk.copy(status = ItemStatus.DISCARDED)))
    runCurrent()
    repository.statusConfirmation!!.complete(Result.success(Unit))
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun pendingStoreCancellationDoesNotReportStatusError() = runTest {
    repository.emitItems(listOf(milk))
    pendingActivityStore.saveFailure = CancellationException("Save cancelled")
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    assertNull(vm.uiState.value.statusError)
    assertTrue(vm.uiState.value.pendingStatusIds.isEmpty())
  }

  @Test
  fun pendingStoreCancellationDuringReplayLeavesStoredActivity() = runTest {
    val stale =
        PendingFridgeActivity(
            id = "missing:EATEN",
            householdId = "test-household",
            userId = "test-user",
            type = MessageType.EATEN,
            itemName = "Missing",
        )
    pendingActivityStore.save(stale)
    pendingActivityStore.removeFailure = CancellationException("Remove cancelled")
    repository.emitItems(listOf(milk))

    viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    assertEquals(listOf(stale), pendingActivityStore.list("test-household", "test-user"))
  }

  @Test
  fun pendingStoreCancellationWhileLoadingReplayIsIgnored() = runTest {
    pendingActivityStore.listFailure = CancellationException("List cancelled")
    repository.emitItems(listOf(milk))

    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    assertFalse(vm.uiState.value.loadFailed)
    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun repeatedActivitySendFailuresNeverDropPendingActivity() = runTest {
    chatRepository.failure = IOException("Chat unavailable")
    val vm = viewModel(pendingStore = pendingActivityStore)
    repeat(4) {
      repository.emitItems(listOf(milk))
      runCurrent()
      vm.setItemStatus(milk.id, ItemStatus.EATEN)
      runCurrent()
      assertEquals(1, pendingActivityStore.list("test-household", "test-user").size)
    }

    // Each round sends once on confirmation and retries once on the snapshot that follows.
    assertEquals(8, chatRepository.attempts.size)
  }

  @Test
  fun nullActivityResultDropsPendingActivity() = runTest {
    chatRepository.returnNull = true
    repository.emitItems(listOf(milk))
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun replayWaitsForPendingWriteToBeConfirmedThenSendsOnce() = runTest {
    pendingActivityStore.save(pendingMilkEaten)
    repository.emitItems(listOf(milk.copy(status = ItemStatus.EATEN)))
    repository.emitSync(confirmed = emptyList(), pending = setOf("milk"))

    viewModel()
    runCurrent()

    assertTrue(chatRepository.attempts.isEmpty())
    assertEquals(1, pendingActivityStore.list("test-household", "test-user").size)

    repository.emitSync(confirmed = listOf(milk.copy(status = ItemStatus.EATEN)))
    runCurrent()

    assertEquals(listOf("milk:EATEN"), chatRepository.activities.map { it.activityId })
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun replayDropsEntryWhenRejectionReachesItemsListenerFirst() = runTest {
    pendingActivityStore.save(pendingMilkEaten)
    repository.emitItems(listOf(milk.copy(status = ItemStatus.EATEN)))
    repository.emitSync(confirmed = emptyList(), pending = setOf("milk"))
    viewModel()
    runCurrent()

    repository.emitItems(listOf(milk))
    runCurrent()
    repository.emitSync(confirmed = listOf(milk))
    runCurrent()

    assertTrue(chatRepository.attempts.isEmpty())
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun replayDropsEntryWhenRejectionReachesSyncBeforeItemsListener() = runTest {
    pendingActivityStore.save(pendingMilkEaten)
    repository.emitItems(listOf(milk.copy(status = ItemStatus.EATEN)))
    repository.emitSync(confirmed = emptyList(), pending = setOf("milk"))
    val vm = viewModel()
    runCurrent()

    // The server rejected the write: the sync snapshot already shows the reverted item while the
    // items listener still serves the locally applied EATEN status.
    repository.emitSync(confirmed = listOf(milk))
    runCurrent()

    assertEquals(ItemStatus.EATEN, vm.uiState.value.items.single().status)
    assertTrue(chatRepository.attempts.isEmpty())
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun quickSuccessiveOfflineActionsKeepBothBadgesAcrossRestart() = runTest {
    repository.emitItems(listOf(milk, bread))
    repository.statusConfirmation = CompletableDeferred()
    repository.emitSync(confirmed = listOf(milk, bread))
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    // The sync listener lags behind the local writes: each item still reads as confirmed ACTIVE.
    repository.emitSync(confirmed = listOf(milk, bread.copy(quantity = 2)))
    runCurrent()
    vm.setItemStatus(bread.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitSync(confirmed = listOf(bread), pending = setOf("milk"))
    runCurrent()

    assertEquals(
        setOf("milk:EATEN", "bread:EATEN"),
        pendingActivityStore.list("test-household", "test-user").map { it.id }.toSet())
    assertTrue(chatRepository.attempts.isEmpty())

    // The app closes before reconnecting, then reopens once both writes are confirmed.
    viewModelStore.clear()
    repository.emitSync(
        confirmed =
            listOf(milk.copy(status = ItemStatus.EATEN), bread.copy(status = ItemStatus.EATEN)))
    viewModel()
    runCurrent()

    assertEquals(
        setOf("milk:EATEN", "bread:EATEN"), chatRepository.activities.map { it.activityId }.toSet())
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun syncObservationFailureLeavesReplayWaiting() = runTest {
    pendingActivityStore.save(pendingMilkEaten)
    repository.emitItems(listOf(milk.copy(status = ItemStatus.EATEN)))
    repository.syncFailure = IOException("Metadata unavailable")

    viewModel()
    runCurrent()

    assertTrue(chatRepository.attempts.isEmpty())
    assertEquals(1, pendingActivityStore.list("test-household", "test-user").size)
  }

  @Test
  fun deletedItemPendingActivityRemovalFailureDoesNotCrash() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(emptyList())
    runCurrent()
    pendingActivityStore.removeFailure = IOException("Disk full")

    repository.statusConfirmation!!.complete(Result.success(Unit))
    runCurrent()

    assertTrue(chatRepository.attempts.isEmpty())
    assertFalse(vm.uiState.value.loadFailed)
  }

  @Test
  fun transientActivityFailureKeepsPendingActivityUntilMaxAttempts() = runTest {
    chatRepository.failure = TransientActivityException(IOException("Offline"))
    repository.emitItems(listOf(milk))
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    assertEquals(1, pendingActivityStore.list("test-household", "test-user").size)

    chatRepository.failure = null
    viewModel(pendingStore = pendingActivityStore)
    runCurrent()
    assertEquals(1, chatRepository.activities.size)
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun transientActivityFailureIsRetriedAfterReconnectInTheSameSession() = runTest {
    chatRepository.failure = TransientActivityException(IOException("Offline"))
    repository.emitItems(listOf(milk))
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    assertTrue(chatRepository.activities.isEmpty())
    assertEquals(1, pendingActivityStore.list("test-household", "test-user").size)

    // The connection drops and comes back: only the cache flag of the snapshot changes.
    val eaten = milk.copy(status = ItemStatus.EATEN)
    repository.emitSync(confirmed = listOf(eaten), isFromCache = true)
    runCurrent()
    chatRepository.failure = null
    repository.emitSync(confirmed = listOf(eaten))
    runCurrent()

    assertEquals(listOf("milk:EATEN"), chatRepository.activities.map { it.activityId })
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun statusWriteOnItemDeletedOnServerClearsPendingActivityInTheSameSession() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    repository.emitSync(confirmed = listOf(milk))
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    // Marked eaten offline: the write waits in the local cache.
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitSync(confirmed = emptyList(), pending = setOf("milk"), isFromCache = true)
    runCurrent()
    assertEquals(1, pendingActivityStore.list("test-household", "test-user").size)

    // Back online: a housemate deleted the item, so the server refuses the status write.
    repository.emitItems(emptyList())
    repository.emitSync(confirmed = emptyList())
    runCurrent()
    repository.statusConfirmation!!.complete(Result.failure(IOException("Not found")))
    runCurrent()

    assertTrue(chatRepository.attempts.isEmpty())
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun deletionSeenAfterRejectedStatusWriteClearsPendingActivity() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    repository.emitSync(confirmed = listOf(milk))
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    // The refusal arrives before the snapshot that shows the deletion.
    repository.statusConfirmation!!.complete(Result.failure(IOException("Not found")))
    runCurrent()
    repository.emitItems(emptyList())
    repository.emitSync(confirmed = emptyList())
    runCurrent()

    assertTrue(chatRepository.attempts.isEmpty())
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun snapshotDuringAnInFlightSendDoesNotSendTheBadgeTwice() = runTest {
    pendingActivityStore.save(pendingMilkEaten)
    val eaten = milk.copy(status = ItemStatus.EATEN)
    repository.emitItems(listOf(eaten))
    chatRepository.sendGate = CompletableDeferred()
    viewModel()
    runCurrent()

    // A second snapshot arrives while the first replay's send is still in flight.
    repository.emitSync(confirmed = listOf(eaten), isFromCache = true)
    runCurrent()
    chatRepository.sendGate!!.complete(Unit)
    runCurrent()

    assertEquals(listOf("milk:EATEN"), chatRepository.attempts.map { it.activityId })
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun reconnectDuringAFailingSendRetriesWithoutAnotherSnapshot() = runTest {
    repository.emitItems(listOf(milk))
    chatRepository.sendGate = CompletableDeferred()
    chatRepository.failNextSend = TransientActivityException(IOException("Offline"))
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    // The reconnect snapshot arrives while the badge send is in flight, then that send fails.
    repository.emitSync(
        confirmed = listOf(milk.copy(status = ItemStatus.EATEN)), isFromCache = true)
    runCurrent()
    chatRepository.sendGate!!.complete(Unit)
    runCurrent()

    assertEquals(listOf("milk:EATEN", "milk:EATEN"), chatRepository.attempts.map { it.activityId })
    assertEquals(listOf("milk:EATEN"), chatRepository.activities.map { it.activityId })
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun replayedSendFailingAfterASkippedSnapshotIsRetried() = runTest {
    pendingActivityStore.save(pendingMilkEaten)
    val eaten = milk.copy(status = ItemStatus.EATEN)
    repository.emitItems(listOf(eaten))
    chatRepository.sendGate = CompletableDeferred()
    chatRepository.failNextSend = TransientActivityException(IOException("Offline"))
    viewModel()
    runCurrent()

    repository.emitSync(confirmed = listOf(eaten), isFromCache = true)
    runCurrent()
    chatRepository.sendGate!!.complete(Unit)
    runCurrent()

    assertEquals(listOf("milk:EATEN"), chatRepository.activities.map { it.activityId })
    assertTrue(pendingActivityStore.list("test-household", "test-user").isEmpty())
  }

  @Test
  fun twoBadgesFailingInTurnDoNotRetryEachOtherWithoutASnapshot() = runTest {
    val pendingBreadEaten = pendingMilkEaten.copy(id = "bread:EATEN", itemName = bread.name)
    pendingActivityStore.save(pendingMilkEaten)
    pendingActivityStore.save(pendingBreadEaten)
    val eaten = listOf(milk.copy(status = ItemStatus.EATEN), bread.copy(status = ItemStatus.EATEN))
    repository.emitItems(eaten)
    chatRepository.sendGate = CompletableDeferred()
    chatRepository.failure = TransientActivityException(IOException("Offline"))
    viewModel()
    runCurrent()

    // A snapshot arrives while the first replay holds the milk send: it skips milk and sends bread.
    repository.emitSync(confirmed = eaten, isFromCache = true)
    runCurrent()
    chatRepository.sendGate!!.complete(Unit)
    runCurrent()
    val attemptsAfterRetries = chatRepository.attempts.size
    advanceUntilIdle()

    // Each badge is sent once per replay and retried once for its own skip, then the queue waits.
    assertEquals(
        mapOf("milk:EATEN" to 2, "bread:EATEN" to 2),
        chatRepository.attempts.groupingBy { it.activityId }.eachCount())
    assertEquals(attemptsAfterRetries, chatRepository.attempts.size)
    assertEquals(2, pendingActivityStore.list("test-household", "test-user").size)
  }

  @Test
  fun replayWithoutChatKeepsThePendingActivity() = runTest {
    pendingActivityStore.save(pendingMilkEaten)
    repository.emitItems(listOf(milk.copy(status = ItemStatus.EATEN)))

    viewModel(chat = null)
    runCurrent()

    assertEquals(1, pendingActivityStore.list("test-household", "test-user").size)
  }

  @Test
  fun confirmedStatusOfAnUnnamedItemPostsNoBadge() = runTest {
    val unnamed = milk.copy(name = " ")
    repository.emitItems(listOf(unnamed))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(unnamed.id, ItemStatus.EATEN)
    runCurrent()
    repository.statusConfirmation!!.complete(Result.success(Unit))
    runCurrent()

    assertEquals(ItemStatus.EATEN, vm.uiState.value.items.single().status)
    assertTrue(chatRepository.attempts.isEmpty())
  }

  @Test
  fun pendingStoreRemoveFailureDoesNotFailStatusChange() = runTest {
    repository.emitItems(listOf(milk))
    pendingActivityStore.removeFailure = IOException("Cannot remove")
    val vm = viewModel(pendingStore = pendingActivityStore)
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    assertEquals(ItemStatus.EATEN, vm.uiState.value.items.single().status)
    assertTrue(vm.uiState.value.statusError == null)
  }

  @Test
  fun confirmedActivityUsesLatestItemName() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(listOf(milk.copy(name = "Oat milk", status = ItemStatus.EATEN)))
    runCurrent()
    repository.statusConfirmation!!.complete(Result.success(Unit))
    runCurrent()

    assertEquals(
        listOf(
            RecordingChatRepository.Activity(
                "test-household", "test-user", "Ann", MessageType.EATEN, "Oat milk", "milk:EATEN")),
        chatRepository.activities)
  }

  @Test
  fun itemMadePrivateBeforeConfirmationDoesNotPostActivity() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(
        listOf(
            milk.copy(
                ownerId = "test-user", sharing = ItemSharing.PERSONAL, status = ItemStatus.EATEN)))
    runCurrent()
    repository.statusConfirmation!!.complete(Result.success(Unit))
    runCurrent()

    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun itemMadeSharedBeforeConfirmationPostsActivity() = runTest {
    val privateItem = milk.copy(ownerId = "test-user", sharing = ItemSharing.PERSONAL)
    repository.emitItems(listOf(privateItem))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(privateItem.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(
        listOf(privateItem.copy(sharing = ItemSharing.SHARED, status = ItemStatus.EATEN)))
    runCurrent()
    assertTrue(chatRepository.activities.isEmpty())

    repository.statusConfirmation!!.complete(Result.success(Unit))
    runCurrent()
    assertEquals(
        listOf(
            RecordingChatRepository.Activity(
                "test-household",
                "test-user",
                "Ann",
                MessageType.EATEN,
                privateItem.name,
                "milk:EATEN")),
        chatRepository.activities)
  }

  @Test
  fun rejectedStatusAfterRollbackDoesNotPostActivity() = runTest {
    repository.emitItems(listOf(milk))
    repository.statusConfirmation = CompletableDeferred()
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(listOf(milk))
    repository.statusConfirmation!!.complete(Result.failure(IOException("Undo")))
    runCurrent()

    assertTrue(chatRepository.activities.isEmpty())
    assertEquals(ItemStatus.ACTIVE, vm.uiState.value.items.single().status)
  }

  @Test
  fun privateItemDoesNotPostActivityAndDiscardMapsToThrown() = runTest {
    val privateItem =
        Item(
            id = "private",
            name = "Private milk",
            ownerId = "test-user",
            householdId = "test-household")
    repository.emitItems(listOf(privateItem, bread))
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(privateItem.id, ItemStatus.EATEN)
    vm.setItemStatus(bread.id, ItemStatus.DISCARDED)
    runCurrent()

    assertEquals(
        listOf(
            RecordingChatRepository.Activity(
                "test-household",
                "test-user",
                "Ann",
                MessageType.THROWN,
                bread.name,
                "bread:THROWN")),
        chatRepository.activities)
  }

  @Test
  fun privateFridgeDoesNotPostActivity() = runTest {
    repository.emitItems(listOf(bread))
    val vm = viewModel(fridgeType = FridgeType.PRIVATE)
    runCurrent()

    vm.setItemStatus(bread.id, ItemStatus.EATEN)
    runCurrent()

    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun activitySendFailureDoesNotFailStatusChange() = runTest {
    repository.emitItems(listOf(milk, bread))
    chatRepository.returnNull = true
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    chatRepository.returnNull = false
    chatRepository.failure = IOException("Chat unavailable")
    vm.setItemStatus(bread.id, ItemStatus.DISCARDED)
    runCurrent()

    assertEquals(
        listOf(ItemStatus.EATEN, ItemStatus.DISCARDED), vm.uiState.value.items.map { it.status })
    assertNull(vm.uiState.value.statusError)
    // Milk is dropped after its permanent failure; bread is retried on the next snapshot.
    assertEquals(
        listOf("milk:EATEN", "bread:THROWN", "bread:THROWN"),
        chatRepository.attempts.map { it.activityId })
    assertTrue(chatRepository.activities.isEmpty())
  }

  @Test
  fun activitySendCancellationDoesNotFailStatusChange() = runTest {
    repository.emitItems(listOf(milk))
    chatRepository.failure = CancellationException("Chat cancelled")
    val vm = viewModel()
    runCurrent()

    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    assertEquals(ItemStatus.EATEN, vm.uiState.value.items.single().status)
    assertNull(vm.uiState.value.statusError)
    assertEquals(1, chatRepository.attempts.size)
  }

  @Test
  fun olderStatusRejectionPreservesNewerStateDraftAndErrorIdentity() = runTest {
    repository.emitItems(listOf(milk))
    val first = CompletableDeferred<Result<Unit>>()
    val second = CompletableDeferred<Result<Unit>>()
    val vm = viewModel()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.visibleItems.collect() }
    runCurrent()
    repository.statusConfirmation = first
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    assertTrue(vm.visibleItems.value.isEmpty())
    repository.emitItems(listOf(milk)) // Firestore rejection rollback restores the active card.
    runCurrent()
    assertEquals(listOf(milk), vm.visibleItems.value)
    repository.statusConfirmation = second
    vm.setItemStatus(milk.id, ItemStatus.DISCARDED)
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    second.complete(Result.failure(IOException("Newer rejection")))
    runCurrent()
    val notice = vm.uiState.value.refusalNotices.single()
    assertEquals(RefusalReason.STATUS_NOT_SYNCED, notice.reason)
    assertEquals(ItemStatus.DISCARDED, vm.uiState.value.items.single().status)
    repository.emitItems(listOf(milk.copy(name = "Newer values")))
    runCurrent()
    vm.openEditItemDialog(milk.id)
    vm.updateName("Unsaved draft")
    first.completeExceptionally(IOException("Older rejection"))
    runCurrent()
    assertEquals(2, repository.statusChanges.size)
    assertEquals("Newer values", vm.uiState.value.items.single().name)
    assertEquals("Unsaved draft", vm.uiState.value.itemName)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    assertSame(notice, vm.uiState.value.refusalNotices.single())
    vm.dismissRefusalNotice(notice)
    assertTrue(vm.uiState.value.refusalNotices.isEmpty())
  }

  @Test
  fun olderStatusFailureIsIgnoredAfterNewerConfirmationSucceeds() = runTest {
    assertOlderStatusFailureIgnored(exceptional = false)
  }

  @Test
  fun olderExceptionalStatusCompletionIsIgnoredAfterNewerConfirmationSucceeds() = runTest {
    assertOlderStatusFailureIgnored(exceptional = true)
  }

  private fun TestScope.assertOlderStatusFailureIgnored(exceptional: Boolean) {
    repository.emitItems(listOf(milk))
    val first = CompletableDeferred<Result<Unit>>()
    val second = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = first
    val vm = viewModel()
    runCurrent()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(listOf(milk))
    runCurrent()
    repository.statusConfirmation = second
    vm.setItemStatus(milk.id, ItemStatus.DISCARDED)
    runCurrent()
    second.complete(Result.success(Unit))
    runCurrent()
    if (exceptional) first.completeExceptionally(IOException("Old failure"))
    else first.complete(Result.failure(IOException("Old failure")))
    runCurrent()

    assertNull(vm.uiState.value.statusError)
    assertEquals(ItemStatus.DISCARDED, vm.uiState.value.items.single().status)
    assertTrue(vm.uiState.value.pendingStatusIds.isEmpty())
    assertEquals(
        listOf(milk.id to ItemStatus.EATEN, milk.id to ItemStatus.DISCARDED),
        repository.statusChanges)
  }

  @Test
  fun newerStatusSubmissionInvalidatesOldFailureBeforeSubmissionCoroutineRuns() = runTest {
    repository.emitItems(listOf(milk))
    val first = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = first
    val vm = viewModel()
    runCurrent()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(listOf(milk))
    runCurrent()
    repository.statusConfirmation = CompletableDeferred()
    // Queue the old callback first, then accept a newer action before either coroutine runs.
    first.complete(Result.failure(IOException("Old failure")))
    vm.setItemStatus(milk.id, ItemStatus.DISCARDED)
    assertEquals(setOf(milk.id), vm.uiState.value.pendingStatusIds)
    runCurrent()

    assertNull(vm.uiState.value.statusError)
    assertEquals(ItemStatus.DISCARDED, vm.uiState.value.items.single().status)
    assertTrue(vm.uiState.value.pendingStatusIds.isEmpty())
    assertFalse(repository.statusConfirmation!!.isCompleted)
  }

  @Test
  fun newerStatusForAnotherItemDoesNotSuppressOriginalItemFailure() = runTest {
    repository.emitItems(listOf(milk, bread))
    val first = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = first
    val vm = viewModel()
    runCurrent()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.statusConfirmation = CompletableDeferred(Result.success(Unit))
    vm.setItemStatus(bread.id, ItemStatus.DISCARDED)
    runCurrent()
    first.complete(Result.failure(IOException("Milk rejected")))
    runCurrent()

    assertEquals(listOf(milk.name), vm.uiState.value.refusalNotices.single().itemNames)
    assertEquals(RefusalReason.STATUS_NOT_SYNCED, vm.uiState.value.refusalNotices.single().reason)
    assertEquals(
        listOf(milk.copy(status = ItemStatus.EATEN), bread.copy(status = ItemStatus.DISCARDED)),
        vm.uiState.value.items)
    assertTrue(vm.uiState.value.pendingStatusIds.isEmpty())
  }

  @Test
  fun cancelledLatestStatusConfirmationDoesNotReportFailureOrCancelOlderWrite() = runTest {
    repository.emitItems(listOf(milk))
    val first = CompletableDeferred<Result<Unit>>()
    val second = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = first
    val vm = viewModel()
    runCurrent()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(listOf(milk))
    runCurrent()
    repository.statusConfirmation = second
    vm.setItemStatus(milk.id, ItemStatus.DISCARDED)
    runCurrent()
    second.cancel(CancellationException("Cancelled confirmation"))
    runCurrent()
    assertNull(vm.uiState.value.statusError)
    assertFalse(first.isCancelled)
    first.complete(Result.failure(IOException("Stale failure after cancellation")))
    runCurrent()
    assertNull(vm.uiState.value.statusError)
    assertEquals(ItemStatus.DISCARDED, vm.uiState.value.items.single().status)
  }

  @Test
  fun statusTargetsOnlyActiveHouseholdItemsAndRespectsDialogs() = runTest {
    repository.emitItems(
        listOf(
            milk,
            bread.copy(status = ItemStatus.EATEN),
            milk.copy(id = "private", ownerId = "test-user", householdId = "other-household"),
            milk.copy(id = "foreign", householdId = "other-household")))
    val vm = viewModel()
    runCurrent()
    listOf("", "missing", bread.id, "private", "foreign").forEach {
      vm.setItemStatus(it, ItemStatus.DISCARDED)
    }
    vm.setItemStatus(milk.id, ItemStatus.ACTIVE)
    vm.openEditItemDialog(milk.id)
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    vm.dismissAddItemDialog()
    vm.requestRemoval(milk.id)
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    vm.cancelRemoval()
    repository.emitItems(emptyList())
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    assertTrue(repository.statusChanges.isEmpty())
    assertTrue(repository.deletedItemIds.isEmpty())
  }

  @Test
  fun clearingViewModelDetachesStatusConfirmationWithoutCancellingWrite() = runTest {
    repository.emitItems(listOf(milk))
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = confirmation
    val vm = viewModel()
    runCurrent()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    viewModelStore.clear()
    assertFalse(confirmation.isCancelled)
    confirmation.complete(Result.failure(IOException("Late rejection")))
    runCurrent()
    assertNull(vm.uiState.value.statusError)
    assertTrue(vm.uiState.value.pendingStatusIds.isEmpty())
  }

  @Test
  fun editPrefillsAllFieldsAndCancelDiscardsChanges() = runTest {
    val original = milk.copy(quantity = 3, category = ItemCategory.DAIRY, expirationDate = Date(0))
    repository.emitItems(listOf(original))
    val vm = viewModel()
    runCurrent()
    vm.openEditItemDialog(milk.id)
    assertEquals(milk.id, vm.uiState.value.editingItemId)
    assertEquals("Milk", vm.uiState.value.itemName)
    assertEquals("3", vm.uiState.value.itemQuantity)
    assertEquals(ItemCategory.DAIRY, vm.uiState.value.itemCategory)
    assertEquals("1970-01-01", vm.uiState.value.expirationDateInput)
    vm.updateName("Changed")
    vm.updateQuantity("5")
    vm.dismissAddItemDialog()
    assertTrue(repository.edits.isEmpty())
    assertNull(vm.uiState.value.editingItemId)
    vm.openEditItemDialog(milk.id)
    assertEquals("Milk", vm.uiState.value.itemName)
    assertEquals("3", vm.uiState.value.itemQuantity)
  }

  @Test
  fun editReflectsTheSharingOfTheItemWithoutChangingIt() = runTest {
    val personal = milk.copy(ownerId = "test-user", sharing = ItemSharing.PERSONAL)
    val shared = bread.copy(sharing = ItemSharing.SHARED)
    repository.emitItems(listOf(personal, shared))
    val vm = viewModel()
    runCurrent()

    vm.openEditItemDialog(shared.id)
    assertEquals(ItemSharing.SHARED, vm.uiState.value.itemSharing)
    vm.dismissAddItemDialog()
    assertEquals(ItemSharing.PERSONAL, vm.uiState.value.itemSharing)

    vm.openEditItemDialog(personal.id)
    assertEquals(ItemSharing.PERSONAL, vm.uiState.value.itemSharing)
    vm.dismissAddItemDialog()

    vm.openEditItemDialog(shared.id)
    vm.updateName("Sourdough")
    vm.saveItem()
    runCurrent()
    assertEquals(listOf(personal, shared.copy(name = "Sourdough")), vm.uiState.value.items)
    // Editing a shared item must not leak its sharing into the next creation.
    assertEquals(ItemSharing.PERSONAL, vm.uiState.value.itemSharing)
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    assertEquals(ItemSharing.PERSONAL, vm.uiState.value.itemSharing)
  }

  @Test
  fun editUpdatesExistingItemAndPreservesLatestMetadata() = runTest {
    repository.emitItems(listOf(milk.copy(ownerId = "original"), bread))
    val vm = viewModel()
    runCurrent()
    vm.openEditItemDialog(milk.id)
    val latest = milk.copy(ownerId = "latest")
    repository.emitItems(listOf(latest, bread))
    runCurrent()
    vm.updateName(" Cheese ")
    vm.updateQuantity(" 4 ")
    vm.updateCategory(ItemCategory.DAIRY)
    vm.updateExpirationDate("2026-12-31")
    vm.saveItem()
    vm.saveItem()
    vm.updateName("Ignored")
    vm.dismissAddItemDialog()
    runCurrent()
    val expected =
        latest.copy(
            name = "Cheese",
            quantity = 4,
            category = ItemCategory.DAIRY,
            expirationDate = ExpirationDates.toDate(LocalDate.of(2026, 12, 31)))
    assertEquals(listOf(expected, bread), vm.uiState.value.items)
    assertEquals(1, repository.edits.size)
    assertEquals(milk.id, repository.edits.single().first)
    assertTrue(repository.addedItems.isEmpty())
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
  }

  @Test
  fun invalidEditInputsNeverSubmitAndOptionalFieldsCanBeCleared() = runTest {
    repository.emitItems(listOf(milk.copy(category = ItemCategory.DAIRY, expirationDate = Date(0))))
    val vm = viewModel()
    runCurrent()
    vm.openEditItemDialog(milk.id)
    vm.updateName(" ")
    vm.saveItem()
    assertEquals(FridgeFormError.NAME_REQUIRED, vm.uiState.value.formError)
    vm.updateName("Milk")
    vm.updateExpirationDate("2026-02-30")
    vm.saveItem()
    assertEquals(FridgeFormError.INVALID_EXPIRATION_DATE, vm.uiState.value.formError)
    vm.updateExpirationDate("")
    listOf("", "0", "-1", "1.5", "abc", "10000", "2147483648").forEach {
      vm.updateQuantity(it)
      vm.saveItem()
      assertEquals(FridgeFormError.INVALID_QUANTITY, vm.uiState.value.formError)
    }
    assertTrue(repository.edits.isEmpty())
    vm.updateQuantity(ItemQuantity.MAX.toString())
    vm.updateCategory(null)
    vm.saveItem()
    runCurrent()
    assertEquals(milk.copy(quantity = ItemQuantity.MAX), vm.uiState.value.items.single())
  }

  @Test
  fun rejectedEditRetainsDraftAndAllowsRetry() = runTest {
    repository.emitItems(listOf(milk))
    repository.editFailure = IOException("Rejected")
    val vm = viewModel()
    runCurrent()
    vm.openEditItemDialog(milk.id)
    vm.updateName("Cheese")
    vm.saveItem()
    runCurrent()
    assertEquals(FridgeFormError.SAVE_FAILED, vm.uiState.value.formError)
    assertEquals("Cheese", vm.uiState.value.itemName)
    assertEquals(listOf(milk), vm.uiState.value.items)
    assertFalse(vm.uiState.value.isSaving)
    repository.editFailure = null
    repository.editException = IOException("Submission failed")
    vm.saveItem()
    runCurrent()
    assertEquals(FridgeFormError.SAVE_FAILED, vm.uiState.value.formError)
    assertEquals("Cheese", vm.uiState.value.itemName)
    assertFalse(vm.uiState.value.isSaving)
    repository.editException = null
    vm.saveItem()
    runCurrent()
    assertEquals("Cheese", vm.uiState.value.items.single().name)
  }

  @Test
  fun queuedEditAppliesOfflineWithoutLoadingAndServerRollbackIsReactive() = runTest {
    repository.emitItems(listOf(milk))
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = confirmation
    val vm = viewModel()
    runCurrent()
    vm.openEditItemDialog(milk.id)
    vm.updateName("Cheese")
    vm.saveItem()
    runCurrent()
    assertEquals("Cheese", vm.uiState.value.items.single().name)
    assertFalse(vm.uiState.value.isSaving)
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    vm.openEditItemDialog(milk.id)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    vm.updateName("New draft")
    val second = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = second
    vm.saveItem()
    vm.saveItem()
    confirmation.complete(Result.success(Unit))
    assertTrue(vm.uiState.value.isSaving)
    runCurrent()
    assertEquals(2, repository.edits.size)
    assertEquals("New draft", vm.uiState.value.items.single().name)
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    vm.openEditItemDialog(milk.id)
    vm.updateName("Unsaved draft")
    repository.emitItems(listOf(milk))
    second.complete(Result.failure(IOException("Permission denied")))
    runCurrent()
    assertEquals(listOf(milk), vm.uiState.value.items)
    val notice = vm.uiState.value.refusalNotices.single()
    assertEquals(RefusalReason.EDIT_NOT_SYNCED, notice.reason)
    assertEquals(listOf("New draft"), notice.itemNames)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    assertEquals("Unsaved draft", vm.uiState.value.itemName)
    vm.dismissRefusalNotice(notice)
    assertTrue(vm.uiState.value.refusalNotices.isEmpty())
  }

  @Test
  fun olderRejectionNeverOverwritesNewerEditAndIsNamedOnceInTheNotice() = runTest {
    repository.emitItems(listOf(milk))
    val first = CompletableDeferred<Result<Unit>>()
    val second = CompletableDeferred<Result<Unit>>()
    val vm = viewModel()
    runCurrent()
    listOf(first, second).forEachIndexed { index, confirmation ->
      repository.editConfirmation = confirmation
      vm.openEditItemDialog(milk.id)
      vm.updateName("Edit $index")
      vm.saveItem()
      runCurrent()
    }
    second.complete(Result.failure(IOException("Newer rejection")))
    runCurrent()
    val newer = vm.uiState.value.refusalNotices.single()
    first.completeExceptionally(IOException("Older rejection"))
    runCurrent()
    assertEquals("Edit 1", vm.uiState.value.items.single().name)
    // The same item, refused twice for the same reason, is named once.
    assertEquals(listOf("Edit 1"), vm.uiState.value.refusalNotices.single().itemNames)
    vm.dismissRefusalNotice(newer)
    assertEquals(listOf("Edit 1"), vm.uiState.value.refusalNotices.single().itemNames)
  }

  @Test
  fun cancelledEditPropagatesWithoutReportingSaveFailure() = runTest {
    repository.emitItems(listOf(milk))
    repository.editFailure = CancellationException("Cancelled")
    val vm = viewModel()
    runCurrent()
    vm.openEditItemDialog(milk.id)
    vm.saveItem()
    runCurrent()
    assertFalse(vm.uiState.value.isSaving)
    assertNull(vm.uiState.value.formError)
    assertEquals(listOf(milk), vm.uiState.value.items)
  }

  @Test
  fun editTargetsOnlyCurrentActiveHouseholdItemsAndNeverInterruptsAnotherDialog() = runTest {
    repository.emitItems(
        listOf(
            milk,
            bread.copy(status = ItemStatus.EATEN),
            milk.copy(id = "private", householdId = "other-household")))
    val vm = viewModel()
    runCurrent()
    listOf("", "unknown", bread.id, "private").forEach(vm::openEditItemDialog)
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    vm.requestRemoval(milk.id)
    vm.openEditItemDialog(milk.id)
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    vm.cancelRemoval()
    vm.openEditItemDialog(milk.id)
    vm.updateName("Oat milk")
    vm.requestRemoval(milk.id)
    assertNull(vm.uiState.value.pendingRemovalItem)
    listOf(listOf(bread), listOf(milk.copy(status = ItemStatus.EATEN))).forEach { changed ->
      repository.emitItems(changed)
      runCurrent()
      vm.saveItem()
      assertEquals(FridgeFormError.SAVE_FAILED, vm.uiState.value.formError)
      assertTrue(repository.edits.isEmpty())
    }
    repository.emitItems(emptyList())
    runCurrent()
    vm.saveItem()
    assertEquals(FridgeFormError.SAVE_FAILED, vm.uiState.value.formError)
    assertTrue(repository.edits.isEmpty())
  }

  @Test
  fun editedFieldsImmediatelyReapplyExistingFiltersAndSorting() = runTest {
    repository.emitItems(
        listOf(milk.copy(category = ItemCategory.DAIRY), bread.copy(category = ItemCategory.DAIRY)))
    val vm = viewModel()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.visibleItems.collect() }
    vm.setCategoryFilter(ItemCategory.DAIRY)
    vm.setSortOrder(FridgeSortOrder.NAME)
    runCurrent()
    vm.openEditItemDialog(milk.id)
    vm.updateName("Apple")
    vm.saveItem()
    runCurrent()
    assertEquals(listOf("Apple", "Bread"), vm.visibleItems.value.map { it.name })
    vm.openEditItemDialog(milk.id)
    vm.updateCategory(ItemCategory.FRUITS)
    vm.saveItem()
    runCurrent()
    assertEquals(listOf(bread.copy(category = ItemCategory.DAIRY)), vm.visibleItems.value)
  }

  @Test
  fun clearingViewModelCancelsConfirmationWaitWithoutCancellingQueuedWrite() = runTest {
    repository.emitItems(listOf(milk))
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = confirmation
    val vm = viewModel()
    runCurrent()
    vm.openEditItemDialog(milk.id)
    vm.saveItem()
    runCurrent()
    viewModelStore.clear()
    runCurrent()
    assertTrue(vm.uiState.value.refusalNotices.isEmpty())
    assertFalse(confirmation.isCancelled)
    assertTrue(confirmation.complete(Result.failure(IOException("Rejected after clear"))))
    runCurrent()
    assertTrue(vm.uiState.value.refusalNotices.isEmpty())
  }

  @Test
  fun offlineRemovalReappliesFiltersAndSortingWithoutAwaitingConfirmation() = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    val apple = milk.copy(id = "apple", name = "Apple", category = ItemCategory.DAIRY)
    val cheese = milk.copy(id = "cheese", name = "Cheese", category = ItemCategory.DAIRY)
    repository.emitItems(listOf(cheese, apple, bread))
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.deleteConfirmation = confirmation
    val vm = viewModel()
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.visibleItems.collect() }
    vm.setCategoryFilter(ItemCategory.DAIRY)
    vm.setSortOrder(FridgeSortOrder.NAME)
    runCurrent()
    vm.requestRemoval(apple.id)
    repository.emitItems(listOf(bread, apple, cheese))
    runCurrent()
    vm.confirmRemoval()
    assertTrue(vm.uiState.value.pendingDeletionIds.isEmpty())
    vm.confirmRemoval()
    runCurrent()
    assertEquals(listOf(apple.id), repository.queuedDeletionIds)
    assertEquals(listOf(cheese), vm.visibleItems.value)
    assertEquals(listOf(bread, cheese), vm.uiState.value.items)
    assertNull(vm.uiState.value.pendingRemovalItem)
    assertFalse(vm.uiState.value.isDeleting)
    assertFalse(confirmation.isCompleted)
    vm.requestRemoval(cheese.id)
    assertEquals(cheese, vm.uiState.value.pendingRemovalItem)
  }

  @Test
  fun removalRejectionRollbackPreservesNewerDialogDraftAndErrorIdentity() = runTest {
    val first = CompletableDeferred<Result<Unit>>()
    val second = CompletableDeferred<Result<Unit>>()
    val vm = loaded(milk, bread)
    repository.deleteConfirmation = first
    delete(vm, milk)
    repository.deleteConfirmation = second
    delete(vm, bread)
    second.complete(Result.failure(IOException("Newer rejection")))
    repository.emitItems(listOf(bread))
    runCurrent()
    val newerError = vm.uiState.value.removalSyncError!!
    assertEquals("Bread", newerError.itemName)
    vm.requestRemoval(bread.id)
    first.completeExceptionally(IOException("Older rejection"))
    repository.emitItems(listOf(milk, bread))
    runCurrent()
    assertEquals(bread, vm.uiState.value.pendingRemovalItem)
    assertEquals(listOf(milk, bread), vm.uiState.value.items)
    vm.dismissRemovalSyncError(newerError)
    assertEquals("Milk", vm.uiState.value.removalSyncError?.itemName)
    vm.cancelRemoval()
    vm.openEditItemDialog(bread.id)
    vm.updateName("Unsaved draft")
    vm.dismissRemovalSyncError(vm.uiState.value.removalSyncError!!)
    assertEquals("Unsaved draft", vm.uiState.value.itemName)
    assertNull(vm.uiState.value.removalSyncError)
  }

  @Test
  fun barcodeScanStoresDetectedValueAndReportsUnreadableImages() = runTest {
    val uri = "content://images/barcode"
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    barcodeScanner.result = BarcodeScanResult.Found(" 0123456789012 ")

    vm.scanBarcodeImage(uri)
    runCurrent()
    assertEquals("0123456789012", vm.uiState.value.barcodeValue)
    assertFalse(vm.uiState.value.barcodeScanFailed)
    assertEquals(listOf(uri), barcodeScanner.scannedUris)

    barcodeScanner.result = BarcodeScanResult.NotFound
    vm.scanBarcodeImage(uri)
    runCurrent()
    assertNull(vm.uiState.value.barcodeValue)
    assertTrue(vm.uiState.value.barcodeScanFailed)

    barcodeScanner.failure = IOException("Unreadable image")
    vm.scanBarcodeImage(uri)
    runCurrent()
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertTrue(vm.uiState.value.barcodeScanFailed)

    viewModelStore.clear()
    assertTrue(barcodeScanner.closed)
  }

  @Test
  fun barcodeScanRequiresAnAddFormAndRejectsConcurrentScans() = runTest {
    val uri = "content://images/barcode"
    val vm = loaded(milk)
    vm.scanBarcodeImage(uri)
    assertTrue(barcodeScanner.scannedUris.isEmpty())

    vm.openEditItemDialog(milk.id)
    vm.scanBarcodeImage(uri)
    assertTrue(barcodeScanner.scannedUris.isEmpty())

    vm.dismissAddItemDialog()
    val result = CompletableDeferred<BarcodeScanResult>()
    barcodeScanner.gate = result
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.scanBarcodeImage(uri)
    runCurrent()
    assertTrue(vm.uiState.value.isScanningBarcode)

    vm.scanBarcodeImage(uri)
    runCurrent()
    assertEquals(listOf(uri), barcodeScanner.scannedUris)

    result.complete(BarcodeScanResult.Found(" "))
    runCurrent()
    assertNull(vm.uiState.value.barcodeValue)
    assertTrue(vm.uiState.value.barcodeScanFailed)
    assertFalse(vm.uiState.value.isScanningBarcode)
  }

  @Test
  fun cancellingBarcodeScanClearsProgressWithoutReportingUnreadableImage() = runTest {
    val scannerGate = CompletableDeferred<BarcodeScanResult>()
    barcodeScanner.gate = scannerGate
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.scanBarcodeImage("content://images/barcode")
    runCurrent()
    val scanJob = vm.viewModelScope.coroutineContext.job.children.last()

    scanJob.cancel()
    runCurrent()

    assertTrue(scanJob.isCancelled)
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertFalse(vm.uiState.value.barcodeScanFailed)
  }

  @Test
  fun barcodeScanResultIsIgnoredAfterDismissAndReopen() = runTest {
    val oldScan = CompletableDeferred<BarcodeScanResult>()
    val newScan = CompletableDeferred<BarcodeScanResult>()
    barcodeScanner.gate = oldScan
    barcodeScanner.ignoreCancellationUris += "content://images/old-barcode"
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.scanBarcodeImage("content://images/old-barcode")
    runCurrent()

    vm.dismissAddItemDialog()
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    assertFalse(vm.uiState.value.isScanningBarcode)

    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("New item")
    barcodeScanner.gate = newScan
    vm.scanBarcodeImage("content://images/new-barcode")
    runCurrent()
    assertTrue(vm.uiState.value.isScanningBarcode)

    oldScan.complete(BarcodeScanResult.Found("OLD-CODE"))
    runCurrent()
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    assertTrue(vm.uiState.value.isScanningBarcode)
    assertEquals("New item", vm.uiState.value.itemName)
    assertNull(vm.uiState.value.barcodeValue)
    assertFalse(vm.uiState.value.barcodeScanFailed)

    newScan.complete(BarcodeScanResult.Found("NEW-CODE"))
    runCurrent()
    assertFalse(vm.uiState.value.isScanningBarcode)
    assertEquals("NEW-CODE", vm.uiState.value.barcodeValue)
  }

  @Test
  fun dismissingBarcodeDialogCancelsTheActiveScanBeforeAnotherStarts() = runTest {
    val oldScan = CompletableDeferred<BarcodeScanResult>()
    barcodeScanner.gate = oldScan
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.scanBarcodeImage("content://images/old-barcode")
    runCurrent()

    vm.dismissAddItemDialog()
    runCurrent()

    assertEquals(listOf("content://images/old-barcode"), barcodeScanner.cancelledUris)
    assertFalse(vm.uiState.value.isScanningBarcode)

    barcodeScanner.gate = CompletableDeferred()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.scanBarcodeImage("content://images/new-barcode")
    runCurrent()

    assertEquals(
        listOf("content://images/old-barcode", "content://images/new-barcode"),
        barcodeScanner.scannedUris)
    assertEquals(listOf("content://images/old-barcode"), barcodeScanner.cancelledUris)
    assertTrue(vm.uiState.value.isScanningBarcode)
  }

  @Test
  fun clearingViewModelCancelsTheActiveBarcodeScan() = runTest {
    barcodeScanner.gate = CompletableDeferred()
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.scanBarcodeImage("content://images/barcode")
    runCurrent()

    viewModelStore.clear()
    runCurrent()

    assertEquals(listOf("content://images/barcode"), barcodeScanner.cancelledUris)
    assertTrue(barcodeScanner.closed)
  }

  @Test
  fun cancelledAndDetachedRemovalConfirmationsNeverReportFailure() = runTest {
    for (clear in listOf(false, true)) {
      val confirmation = CompletableDeferred<Result<Unit>>()
      repository.deleteConfirmation = confirmation
      val vm = loaded(milk)
      delete(vm, milk)
      if (clear) {
        viewModelStore.clear()
        assertFalse(confirmation.isCancelled)
        confirmation.complete(Result.failure(IOException("Rejected after clear")))
      } else confirmation.cancel()
      runCurrent()
      assertNull(vm.uiState.value.removalSyncError)
      assertFalse(vm.uiState.value.removalFailed)
      assertFalse(vm.uiState.value.isDeleting)
      assertTrue(vm.uiState.value.items.isEmpty())
    }
  }

  @Test
  fun cancelledRemovalResetsPendingWithoutReportingFailure() = runTest {
    repository.emitItems(listOf(milk))
    repository.deleteFailure = CancellationException("Deletion cancelled")
    val viewModel = viewModel()
    runCurrent()
    viewModel.requestRemoval(milk.id)
    viewModel.confirmRemoval()
    assertTrue(viewModel.uiState.value.isDeleting)
    runCurrent()

    assertFalse(viewModel.uiState.value.isDeleting)
    assertFalse(viewModel.uiState.value.removalFailed)
    assertEquals(listOf(milk), viewModel.uiState.value.items)
    assertEquals(milk, viewModel.uiState.value.pendingRemovalItem)
    assertEquals(listOf(milk.id), repository.deletedItemIds)
  }

  @Test
  fun requestingAndCancellingRemovalDoesNotDelete() = runTest {
    repository.emitItems(listOf(milk))
    val viewModel = viewModel()
    runCurrent()
    viewModel.requestRemoval(milk.id)

    assertEquals(milk, viewModel.uiState.value.pendingRemovalItem)
    assertTrue(repository.deletedItemIds.isEmpty())
    viewModel.cancelRemoval()
    viewModel.confirmRemoval()
    runCurrent()
    assertNull(viewModel.uiState.value.pendingRemovalItem)
    assertEquals(listOf(milk), viewModel.uiState.value.items)
    assertTrue(repository.deletedItemIds.isEmpty())
  }

  @Test
  fun successfulRemovalUsesQueuedDeletionAndWaitsForLocalSnapshot() = runTest {
    repository.emitItems(listOf(milk, bread))
    repository.emitOnDelete = false
    repository.deleteConfirmation = CompletableDeferred()
    val viewModel = viewModel()
    runCurrent()
    viewModel.requestRemoval(milk.id)
    viewModel.confirmRemoval()
    runCurrent()

    assertEquals(listOf(milk.id), repository.deletedItemIds)
    assertEquals(listOf(milk.id), repository.queuedDeletionIds)
    assertEquals(setOf(milk.id), viewModel.uiState.value.pendingDeletionIds)
    viewModel.requestRemoval(milk.id)
    viewModel.confirmRemoval()
    viewModel.openEditItemDialog(milk.id)
    ItemStatus.entries.forEach { viewModel.setItemStatus(milk.id, it) }
    runCurrent()
    assertNull(viewModel.uiState.value.pendingRemovalItem)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertTrue(repository.edits.isEmpty())
    viewModel.openEditItemDialog(bread.id)
    assertTrue(viewModel.uiState.value.isAddItemDialogOpen)
    viewModel.dismissAddItemDialog()
    repository.statusConfirmation = CompletableDeferred()
    viewModel.setItemStatus(bread.id, ItemStatus.EATEN)
    runCurrent()
    assertEquals(listOf(bread.id to ItemStatus.EATEN), repository.statusChanges)
    val old = repository.deleteConfirmation!!
    assertFalse(old.isCompleted)
    repository.emitItems(listOf(bread))
    runCurrent()
    assertEquals(listOf(bread), viewModel.uiState.value.items)
    assertNull(viewModel.uiState.value.pendingRemovalItem)
    assertFalse(viewModel.uiState.value.isDeleting)
    assertFalse(viewModel.uiState.value.removalFailed)
    assertTrue(viewModel.uiState.value.pendingDeletionIds.isEmpty())
    repository.emitItems(listOf(milk, bread)) // Rollback, then a newer deletion of the same ID.
    runCurrent()
    repository.deleteConfirmation = CompletableDeferred()
    delete(viewModel, milk)
    old.complete(Result.failure(IOException("Old rejection")))
    runCurrent()
    assertEquals(setOf(milk.id), viewModel.uiState.value.pendingDeletionIds)
    delete(viewModel, milk)
    assertEquals(listOf(milk.id, milk.id), repository.deletedItemIds)
    assertEquals(listOf(milk, bread), viewModel.uiState.value.items)
    repository.deleteConfirmation!!.complete(Result.failure(IOException("New rejection")))
    runCurrent()
    assertTrue(viewModel.uiState.value.pendingDeletionIds.isEmpty())
    repository.deleteConfirmation = CompletableDeferred()
    delete(viewModel, milk)
    repository.deleteConfirmation!!.complete(Result.success(Unit))
    runCurrent()
    assertEquals(setOf(milk.id), viewModel.uiState.value.pendingDeletionIds)
    repository.emitItems(listOf(bread))
    runCurrent()
    assertTrue(viewModel.uiState.value.pendingDeletionIds.isEmpty())
  }

  @Test
  fun removingTheLastItemLeavesAnEmptyInventory() = runTest {
    repository.emitItems(listOf(milk))
    val viewModel = viewModel()
    runCurrent()
    viewModel.requestRemoval(milk.id)
    viewModel.confirmRemoval()
    runCurrent()

    assertTrue(viewModel.uiState.value.items.isEmpty())
    assertFalse(viewModel.uiState.value.isLoading)
    assertNull(viewModel.uiState.value.pendingRemovalItem)
  }

  @Test
  fun failedRemovalRetainsTheItemAndAllowsRetry() = runTest {
    repository.emitItems(listOf(milk))
    repository.returnFalseOnDelete = true
    val viewModel = viewModel()
    runCurrent()
    viewModel.requestRemoval(milk.id)
    viewModel.confirmRemoval()
    runCurrent()

    assertEquals(listOf(milk), viewModel.uiState.value.items)
    assertEquals(milk, viewModel.uiState.value.pendingRemovalItem)
    assertTrue(viewModel.uiState.value.removalFailed)
    assertFalse(viewModel.uiState.value.isDeleting)
    assertTrue(viewModel.uiState.value.pendingDeletionIds.isEmpty())
    repository.returnFalseOnDelete = false
    viewModel.confirmRemoval()
    runCurrent()
    assertEquals(listOf(milk.id, milk.id), repository.deletedItemIds)
    assertTrue(viewModel.uiState.value.items.isEmpty())
    assertFalse(viewModel.uiState.value.removalFailed)
  }

  @Test
  fun removalExceptionRetainsTheItemAndAllowsRetry() = runTest {
    repository.emitItems(listOf(milk))
    repository.deleteException = IOException("Delete failed")
    val viewModel = viewModel()
    runCurrent()
    viewModel.requestRemoval(milk.id)
    viewModel.confirmRemoval()
    runCurrent()

    assertEquals(listOf(milk), viewModel.uiState.value.items)
    assertTrue(viewModel.uiState.value.removalFailed)
    assertEquals(milk, viewModel.uiState.value.pendingRemovalItem)
    assertFalse(viewModel.uiState.value.isDeleting)
    assertNull(viewModel.uiState.value.formError)
    assertFalse(viewModel.uiState.value.isSaving)
    assertTrue(viewModel.uiState.value.pendingDeletionIds.isEmpty())
    repository.deleteException = null
    viewModel.confirmRemoval()
    runCurrent()
    assertTrue(viewModel.uiState.value.items.isEmpty())
  }

  @Test
  fun pendingRemovalPreventsDuplicateRequestsAndCancellation() = runTest {
    repository.emitItems(listOf(milk, bread))
    val viewModel = viewModel()
    runCurrent()
    viewModel.requestRemoval(milk.id)
    viewModel.confirmRemoval()
    viewModel.confirmRemoval()
    viewModel.cancelRemoval()
    viewModel.requestRemoval(bread.id)
    assertTrue(viewModel.uiState.value.isDeleting)
    assertEquals(milk, viewModel.uiState.value.pendingRemovalItem)
    assertEquals(listOf(milk, bread), viewModel.uiState.value.items)
    runCurrent()
    assertEquals(listOf(milk.id), repository.deletedItemIds)
    assertEquals(listOf(bread), viewModel.uiState.value.items)
    assertFalse(viewModel.uiState.value.isDeleting)
  }

  @Test
  fun inactiveItemsCannotBeRequestedForRemovalAndInvalidateOpenConfirmation() = runTest {
    val vm = viewModel()
    for (status in listOf(ItemStatus.EATEN, ItemStatus.DISCARDED)) {
      repository.emitItems(listOf(milk.copy(status = status)))
      runCurrent()
      vm.requestRemoval(milk.id)
      assertNull(vm.uiState.value.pendingRemovalItem)
      repository.emitItems(listOf(milk))
      runCurrent()
      vm.requestRemoval(milk.id)
      assertEquals(milk, vm.uiState.value.pendingRemovalItem)
      repository.emitItems(listOf(milk.copy(status = status)))
      runCurrent()
      assertNull(vm.uiState.value.pendingRemovalItem)
      vm.confirmRemoval()
      runCurrent()
    }
    assertTrue(repository.deletedItemIds.isEmpty())
  }

  @Test
  fun inventoryChangeBeforeQueuedRemovalStartsPreventsDeletionAndReleasesLock() = runTest {
    val vm = viewModel()
    for (updatedItems in listOf(emptyList(), listOf(milk.copy(status = ItemStatus.EATEN)))) {
      repository.emitItems(listOf(milk, bread))
      runCurrent()
      vm.requestRemoval(milk.id)
      // Queue the snapshot before the deletion coroutine, while confirmation still sees Milk.
      repository.emitItems(updatedItems)
      vm.confirmRemoval()
      assertTrue(vm.uiState.value.isDeleting)
      runCurrent()
      assertFalse(vm.uiState.value.isDeleting)
      assertNull(vm.uiState.value.pendingRemovalItem)
      assertFalse(vm.uiState.value.removalFailed)
    }
    assertTrue(repository.deletedItemIds.isEmpty())
    repository.emitItems(listOf(bread))
    runCurrent()
    delete(vm, bread)
    assertEquals(listOf(bread.id), repository.queuedDeletionIds)
  }

  @Test
  fun unknownAndBlankIdsNeverDelete() = runTest {
    val inactive = bread.copy(status = ItemStatus.EATEN)
    repository.emitItems(listOf(milk, inactive, milk.copy(id = "foreign", householdId = "other")))
    val viewModel = viewModel()
    runCurrent()
    listOf("unknown", "", " ", inactive.id, "foreign").forEach { id ->
      viewModel.requestRemoval(id)
      viewModel.confirmRemoval()
    }
    runCurrent()
    assertTrue(repository.deletedItemIds.isEmpty())
    assertNull(viewModel.uiState.value.pendingRemovalItem)
    assertEquals(listOf(milk, inactive), viewModel.uiState.value.items)
  }

  @Test
  fun lookupProductFromImageScansThenReturnsCatalogDetails() = runTest {
    val imageUri = "content://photos/barcode/42"
    val product = ProductDetails("1234567890123", "Oat milk", "Oat Co")
    barcodeScanner.result = BarcodeScanResult.Found(" 1234567890123 ")
    catalogResult = Found(product)
    val vm = viewModel()

    assertEquals(Found(product), vm.lookupProductFromImage(imageUri))
    assertEquals(listOf(imageUri), barcodeScanner.scannedUris)
    assertEquals(listOf("1234567890123"), lookedUpBarcodes)
  }

  @Test
  fun lookupProductFromImageReturnsNotFoundWhenImageHasNoBarcode() = runTest {
    val vm = viewModel()

    assertEquals(Failure(Reason.INVALID_BARCODE), vm.lookupProductFromImage("content://photo/42"))
    assertEquals(1, barcodeScanner.scannedUris.size)
    assertTrue(lookedUpBarcodes.isEmpty())
  }

  @Test
  fun lookupProductFromImageReturnsCatalogNotFound() = runTest {
    barcodeScanner.result = BarcodeScanResult.Found("1234567890123")
    catalogResult = ProductLookupResult.NotFound
    val vm = viewModel()

    assertEquals(ProductLookupResult.NotFound, vm.lookupProductFromImage("content://photo/42"))
    assertEquals(listOf("1234567890123"), lookedUpBarcodes)
  }

  @Test
  fun lookupProductFromImageReturnsCatalogFailureUnchanged() = runTest {
    barcodeScanner.result = BarcodeScanResult.Found("1234567890123")
    catalogResult = Failure(Reason.NETWORK)
    val vm = viewModel()

    assertEquals(Failure(Reason.NETWORK), vm.lookupProductFromImage("content://photo/42"))
    assertEquals(listOf("1234567890123"), lookedUpBarcodes)
  }

  @Test
  fun lookupProductFromImageDistinguishesScannerFailureFromMissingBarcode() = runTest {
    barcodeScanner.failure = IOException("Image access failed")
    val vm = viewModel()

    assertEquals(Failure(Reason.SCANNER_FAILURE), vm.lookupProductFromImage("content://photo/42"))
    assertTrue(lookedUpBarcodes.isEmpty())
  }

  @Test
  fun lookupProductFromImageRethrowsScannerCancellation() = runTest {
    val cancellation = CancellationException("cancelled")
    barcodeScanner.failure = cancellation
    val vm = viewModel()

    val actual =
        try {
          vm.lookupProductFromImage("content://photo/42")
          null
        } catch (exception: CancellationException) {
          exception
        }
    assertSame(cancellation, actual)
    assertTrue(lookedUpBarcodes.isEmpty())
  }

  @Test
  fun anItemRemovedFromTheInventoryBeforeConfirmationNeverDeletes() = runTest {
    repository.emitItems(listOf(milk))
    val viewModel = viewModel()
    runCurrent()
    viewModel.requestRemoval(milk.id)
    repository.emitItems(emptyList())
    runCurrent()
    assertNull(viewModel.uiState.value.pendingRemovalItem)
    viewModel.confirmRemoval()
    runCurrent()

    assertTrue(repository.deletedItemIds.isEmpty())
    assertNull(viewModel.uiState.value.pendingRemovalItem)
    assertFalse(viewModel.uiState.value.isDeleting)
  }

  @Test
  fun removalDoesNotInterruptAnOpenAddItemDraft() = runTest {
    repository.emitItems(listOf(milk))
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Cheese")
    viewModel.requestRemoval(milk.id)
    viewModel.confirmRemoval()
    runCurrent()

    assertTrue(repository.deletedItemIds.isEmpty())
    assertNull(viewModel.uiState.value.pendingRemovalItem)
    assertEquals("Cheese", viewModel.uiState.value.itemName)
    assertTrue(viewModel.uiState.value.isAddItemDialogOpen)
  }

  @Test
  fun formOpenedForABarcodeAsksForThePhotoOnceAndClosesWithIt() = runTest {
    val vm = viewModel()
    runCurrent()
    vm.openAddItemDialog(fromAddButton = AddItemMethod.BARCODE)
    with(vm.uiState.value) {
      assertTrue(isAddItemDialogOpen)
      assertEquals(AddItemMethod.BARCODE, addButtonMethod)
      assertTrue(scanBarcodeOnOpen)
      assertTrue(closeOnBarcodeCancel)
    }

    vm.barcodeScanOpened()
    assertFalse(vm.uiState.value.scanBarcodeOnOpen)
    assertTrue(vm.uiState.value.closeOnBarcodeCancel)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
  }

  @Test
  fun manualOptionOpensTheFormWithoutThePhoto() = runTest {
    val vm = viewModel()
    runCurrent()
    vm.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL)
    with(vm.uiState.value) {
      assertTrue(isAddItemDialogOpen)
      assertEquals(AddItemMethod.MANUAL, addButtonMethod)
      assertFalse(scanBarcodeOnOpen)
      assertFalse(closeOnBarcodeCancel)
    }
  }

  @Test
  fun dismissingClearsHowTheAddButtonOpenedTheFormWithoutReportingASave() = runTest {
    val vm = viewModel()
    runCurrent()
    vm.openAddItemDialog(fromAddButton = AddItemMethod.BARCODE)
    vm.dismissAddItemDialog()
    with(vm.uiState.value) {
      assertFalse(isAddItemDialogOpen)
      assertNull(addButtonMethod)
      assertFalse(scanBarcodeOnOpen)
      assertFalse(closeOnBarcodeCancel)
      assertFalse(addButtonItemSaved)
    }
  }

  @Test
  fun savingAnAddButtonFormKeepsTheSaveUntilItIsHandled() = runTest {
    val vm = viewModel()
    runCurrent()
    vm.openAddItemDialog(fromAddButton = AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    with(vm.uiState.value) {
      assertFalse(isAddItemDialogOpen)
      assertNull(addButtonMethod)
      // Kept for a host that may be recreated meanwhile.
      assertTrue(addButtonItemSaved)
    }
    vm.addButtonSaveHandled()
    assertFalse(vm.uiState.value.addButtonItemSaved)
  }

  private fun TestScope.loaded(vararg items: Item): FridgeViewModel {
    repository.emitItems(items.toList())
    return viewModel().also { runCurrent() }
  }

  private fun TestScope.delete(vm: FridgeViewModel, item: Item) {
    vm.requestRemoval(item.id)
    vm.confirmRemoval()
    runCurrent()
  }

  private fun viewModel(
      householdId: String = "test-household",
      fridgeType: FridgeType = FridgeType.SHARED,
      directory: TestMemberNames = testMemberNameRepository(),
      profiles: PseudoRepository = testPseudoRepository(),
      preferences: ExpirationPreferencesRepository = FakeExpirationPreferencesRepository(),
      senderName: String = "Ann",
      pendingStore: PendingFridgeActivityStore = pendingActivityStore,
      items: ItemRepository = repository,
      photoCache: FridgeImageCacheSession? = null,
      categorySuggester: CategorySuggester = CategorySuggester { null },
      today: () -> LocalDate = { STATUS_TODAY },
      foodCatalog: FoodCatalog? = null,
      chat: ChatRepository? = chatRepository,
  ): FridgeViewModel =
      FridgeViewModel(
              items,
              RefusedWriteExplainer(items, REFUSAL_READ_TIMEOUT_MS),
              "test-user",
              householdId,
              imageSelector,
              barcodeScanner,
              productCatalogRepository,
              expirationPreferences = ExpirationPreferencesProvider(preferences),
              pseudoRepository = profiles,
              fridgeType = fridgeType,
              today = today,
              memberNameRepository = directory,
              currentUserDisplayName = null,
              chatRepository = chat,
              activitySenderName = senderName,
              pendingActivityStore = pendingStore,
              photoCache = photoCache,
              categorySuggester = categorySuggester,
              foodDefaults = foodCatalog,
          )
          .also { viewModelStore.put("fridge", it) }

  private fun TestScope.observedStatuses(vm: FridgeViewModel): Map<String, ExpiryStatus> {
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.expiryStatuses.collect {} }
    runCurrent()
    return vm.expiryStatuses.value
  }

  private fun expiringIn(id: String, days: Long) =
      item(id).copy(expirationDate = ExpirationDates.toDate(STATUS_TODAY.plusDays(days)))

  private val statusItems =
      listOf(
          expiringIn("old", -1),
          expiringIn("today", 0),
          expiringIn("next", 1),
          expiringIn("edge", 3),
          expiringIn("far", 4))

  @Test
  fun expiryStatusesUseTheDefaultWindowWhenNothingWasSaved() = runTest {
    repository.emitItems(statusItems)

    assertEquals(
        mapOf(
            "old" to ExpiryStatus.EXPIRED,
            "today" to ExpiryStatus.EXPIRED,
            "next" to ExpiryStatus.SOON,
            "edge" to ExpiryStatus.SOON,
            "far" to ExpiryStatus.NORMAL),
        observedStatuses(viewModel()))
  }

  @Test
  fun expiryStatusesFollowTheUsersSavedWindow() = runTest {
    val preferences =
        FakeExpirationPreferencesRepository(
            mapOf("test-user" to ExpirationPreferences(soonDays = 4)))
    repository.emitItems(statusItems)

    assertEquals(ExpiryStatus.SOON, observedStatuses(viewModel(preferences = preferences))["far"])
  }

  @Test
  fun expiryStatusesIgnoreAnotherUsersWindow() = runTest {
    val preferences =
        FakeExpirationPreferencesRepository(
            mapOf("someone-else" to ExpirationPreferences(soonDays = 40)))
    repository.emitItems(statusItems)

    assertEquals(ExpiryStatus.NORMAL, observedStatuses(viewModel(preferences = preferences))["far"])
  }

  @Test
  fun expiryStatusesUpdateWhenThePreferenceChanges() = runTest {
    val preferences = FakeExpirationPreferencesRepository()
    val vm = viewModel(preferences = preferences)
    repository.emitItems(statusItems)
    observedStatuses(vm)

    preferences.save("test-user", ExpirationPreferences(soonDays = 4))
    runCurrent()

    assertEquals(ExpiryStatus.SOON, vm.expiryStatuses.value["far"])
  }

  @Test
  fun expiryStatusesUpdateWhenTheItemsChange() = runTest {
    val vm = viewModel()
    repository.emitItems(listOf(expiringIn("milk", 10)))
    observedStatuses(vm)

    repository.emitItems(listOf(expiringIn("milk", 0)))
    runCurrent()

    assertEquals(mapOf("milk" to ExpiryStatus.EXPIRED), vm.expiryStatuses.value)
  }

  @Test
  fun expiryStatusesFallBackToTheDefaultWindowWhenPreferencesCannotBeRead() = runTest {
    val preferences = FakeExpirationPreferencesRepository()
    preferences.readFailure = IOException("offline")
    repository.emitItems(statusItems)

    val statuses = observedStatuses(viewModel(preferences = preferences))

    assertEquals(ExpiryStatus.SOON, statuses["edge"])
    assertEquals(ExpiryStatus.NORMAL, statuses["far"])
  }

  @Test
  fun expiryStatusesAreEmptyWithoutItems() = runTest {
    assertEquals(emptyMap<String, ExpiryStatus>(), observedStatuses(viewModel()))
  }

  private fun TestScope.observedOwners(vm: FridgeViewModel): List<OwnerOption> {
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.ownerOptions.collect {} }
    runCurrent()
    return vm.ownerOptions.value
  }

  @Test
  fun ownerOptionsShowPseudosSortedWithoutLeakingMissingOnesFirst() = runTest {
    val vm =
        viewModel(
            directory =
                testMemberNameRepository(mapOf("u1" to "zoe", "u2" to "Alice", "u3" to "  ")))
    repository.emitItems(
        listOf(
            item("a", ownerId = "u1"),
            item("b", ownerId = "u2"),
            item("c", ownerId = "u3"),
            item("d", ownerId = "u1"),
            item("e", ownerId = "")))

    assertEquals(
        listOf(OwnerOption("u2", "Alice"), OwnerOption("u1", "zoe"), OwnerOption("u3", null)),
        observedOwners(vm))
  }

  @Test
  fun ownerOptionsFollowPseudoChanges() = runTest {
    val directory = testMemberNameRepository(mapOf("u1" to "Old"))
    val vm = viewModel(directory = directory)
    repository.emitItems(listOf(item("a", ownerId = "u1")))
    observedOwners(vm)

    directory.names.value = mapOf("u1" to "New")
    runCurrent()

    assertEquals(listOf(OwnerOption("u1", "New")), vm.ownerOptions.value)
  }

  @Test
  fun suspendedNamePublicationDoesNotBlockUiStateAndCancelsStaleQueue() = runTest {
    val directory = testMemberNameRepository().also { it.queueGate = CompletableDeferred() }
    val profiles = FakePseudoRepository(mapOf("test-user" to "First"))
    val vm = viewModel(directory = directory, profiles = profiles)
    val milk =
        Item(id = "milk", name = "Milk", ownerId = "test-user", householdId = "test-household")
    repository.emitItems(listOf(milk))
    runCurrent()
    assertEquals(1, directory.queueAttempts)
    assertEquals("First", vm.uiState.value.ownerNames["test-user"])
    profiles.setPseudo("test-user", "Second")
    directory.names.value = mapOf("peer" to "Peer")
    runCurrent()
    assertEquals("Second", vm.uiState.value.ownerNames["test-user"])
    assertEquals("Peer", vm.uiState.value.ownerNames["peer"])
    assertEquals(listOf(milk), vm.uiState.value.items)
    assertEquals(2, directory.queueAttempts)
    assertEquals(1, directory.cancelledQueues)
    assertTrue(directory.published.isEmpty())
    viewModelStore.clear()
    runCurrent()
    assertEquals(2, directory.cancelledQueues)
    assertFalse(checkNotNull(directory.queueGate).isCompleted)
  }

  @Test
  fun ownerOptionsUseFallbackWhenDirectoryIsEmptyOrFails() = runTest {
    repository.emitItems(listOf(item("a", ownerId = "u1")))
    assertEquals(listOf(OwnerOption("u1", null)), observedOwners(viewModel()))
    val denied = testMemberNameRepository().also { it.failure = IllegalStateException("denied") }
    assertEquals(listOf(OwnerOption("u1", null)), observedOwners(viewModel(directory = denied)))
  }

  @Test
  fun realNonBlankContextIsRequired() {
    assertThrows(IllegalArgumentException::class.java) {
      FridgeViewModel(
          repository,
          RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
          " ",
          "test-household",
          imageSelector,
          barcodeScanner,
          productCatalogRepository,
          expirationPreferences =
              ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
          fridgeType = FridgeType.SHARED,
          memberNameRepository = testMemberNameRepository(),
          currentUserDisplayName = null,
          pseudoRepository = testPseudoRepository(),
      )
    }
    assertThrows(IllegalArgumentException::class.java) {
      FridgeViewModel(
          repository,
          RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
          "test-user",
          "",
          imageSelector,
          barcodeScanner,
          productCatalogRepository,
          expirationPreferences =
              ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
          fridgeType = FridgeType.SHARED,
          memberNameRepository = testMemberNameRepository(),
          currentUserDisplayName = null,
          pseudoRepository = testPseudoRepository(),
      )
    }

    assertTrue(repository.requestedHouseholdIds.isEmpty())
  }

  @Test
  fun observesTheFridgeOfTheUserInTheRequestedHousehold() = runTest {
    val shared =
        Item(
            id = "shared",
            name = "Milk",
            householdId = "test-household",
            sharing = ItemSharing.SHARED)
    val mine = Item(id = "mine", ownerId = "test-user", householdId = "test-household")
    repository.emitItems(
        listOf(
            shared,
            mine,
            // Never shown: another member's personal item, and items of another household.
            Item(id = "theirs", ownerId = "other-member", householdId = "test-household"),
            Item(id = "other", householdId = "other-household", sharing = ItemSharing.SHARED),
            Item(id = "other-personal", ownerId = "test-user", householdId = "other-household")))
    val viewModel = viewModel()
    runCurrent()

    assertEquals(listOf("test-household"), repository.requestedHouseholdIds)
    assertEquals(listOf("test-user"), repository.requestedUserIds)
    assertEquals(listOf(shared, mine), viewModel.uiState.value.items)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun anotherMembersPersonalItemAppearsOnlyOnceTheyShareIt() = runTest {
    val theirs =
        Item(
            id = "theirs",
            name = "Cheese",
            ownerId = "other-member",
            householdId = "test-household")
    repository.emitItems(listOf(theirs))
    val viewModel = viewModel()
    runCurrent()
    assertTrue(viewModel.uiState.value.items.isEmpty())

    val shared = theirs.copy(sharing = ItemSharing.SHARED)
    repository.emitItems(listOf(shared))
    runCurrent()
    assertEquals(listOf(shared), viewModel.uiState.value.items)

    repository.emitItems(listOf(theirs))
    runCurrent()
    assertTrue(viewModel.uiState.value.items.isEmpty())
  }

  @Test
  fun newItemsArePersonalAndSearchForAnImage() = runTest {
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.saveItem()
    runCurrent()

    val saved = repository.addedItems.single()
    assertEquals("test-user", saved.ownerId)
    assertEquals("test-household", saved.householdId)
    assertEquals(ItemSharing.PERSONAL, saved.sharing)
    assertFalse(saved.isShared)
    assertEquals(listOf("Milk"), imageRepository.titles)
    assertEquals(listOf(saved.copy(id = "item-1")), viewModel.uiState.value.items)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertNull(viewModel.uiState.value.formError)
  }

  @Test
  fun uiStateExposesTheFridgeTypeFromTheStart() = runTest {
    for (type in FridgeType.values()) {
      val viewModel = viewModel(fridgeType = type)
      assertEquals(type, viewModel.uiState.value.fridgeType)
    }
  }

  @Test
  fun sharedFridgeLetsTheUserShareANewItem() = runTest {
    val viewModel = viewModel(fridgeType = FridgeType.SHARED)
    runCurrent()
    assertEquals(FridgeType.SHARED, viewModel.uiState.value.fridgeType)
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.updateSharing(ItemSharing.SHARED)
    assertEquals(ItemSharing.SHARED, viewModel.uiState.value.itemSharing)
    viewModel.saveItem()
    runCurrent()

    val saved = repository.addedItems.single()
    assertEquals(ItemSharing.SHARED, saved.sharing)
    assertTrue(saved.isShared)
    // The choice does not leak into the next item.
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    assertEquals(ItemSharing.PERSONAL, viewModel.uiState.value.itemSharing)
  }

  @Test
  fun sharingChoiceIsResetWhenTheDialogIsDismissed() = runTest {
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateSharing(ItemSharing.SHARED)
    viewModel.dismissAddItemDialog()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)

    assertEquals(ItemSharing.PERSONAL, viewModel.uiState.value.itemSharing)
  }

  @Test
  fun privateFridgeNeverSharesItems() = runTest {
    val viewModel = viewModel(fridgeType = FridgeType.PRIVATE)
    runCurrent()
    assertEquals(FridgeType.PRIVATE, viewModel.uiState.value.fridgeType)
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.updateSharing(ItemSharing.SHARED)
    assertEquals(ItemSharing.PERSONAL, viewModel.uiState.value.itemSharing)
    viewModel.saveItem()
    runCurrent()

    assertEquals(ItemSharing.PERSONAL, repository.addedItems.single().sharing)
  }

  @Test
  fun savingUsesExplicitContextAndTrimsOptionalValues() = runTest {
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("  Milk  ")
    viewModel.updateCategory(ItemCategory.DAIRY)
    viewModel.updateExpirationDate("  2026-10-12  ")
    viewModel.saveItem()
    runCurrent()

    val expected =
        Item(
            name = "Milk",
            ownerId = "test-user",
            householdId = "test-household",
            expirationDate = ExpirationDates.toDate(LocalDate.of(2026, 10, 12)),
            category = ItemCategory.DAIRY)
    assertEquals(listOf(expected), repository.addedItems)
    assertEquals(listOf(expected.copy(id = "item-1")), viewModel.uiState.value.items)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertFalse(viewModel.uiState.value.isSaving)
    assertEquals("", viewModel.uiState.value.itemName)
    assertNull(viewModel.uiState.value.formError)
  }

  @Test
  fun changingTheManualNameReplacesTheSuggestionAndSaveUsesTheCurrentCategory() = runTest {
    val vm = categoryViewModel()
    runCurrent()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("chips salee")
    assertEquals(ItemCategory.PANTRY, vm.uiState.value.itemCategory)

    vm.updateName("beurre doux")
    assertEquals(ItemCategory.DAIRY, vm.uiState.value.itemCategory)
    vm.saveItem()
    runCurrent()

    val saved = repository.addedItems.single()
    assertEquals("beurre doux", saved.name)
    assertEquals(ItemCategory.DAIRY, saved.category)
  }

  @Test
  fun manuallyTypingAfterABarcodeLookupMissSuggestsACategory() = runTest {
    val vm = categoryViewModel()
    vm.openAddItemDialog(fromAddButton = AddItemMethod.BARCODE)
    vm.barcodeScanOpened()
    assertTrue(runCatching { vm.confirmBarcodeValue("4006381333931") }.isFailure)
    assertEquals(BarcodeLookupError.NOT_FOUND, vm.uiState.value.barcodeLookupError)
    assertFalse(vm.uiState.value.closeOnBarcodeCancel)

    vm.updateName("chips salee")
    assertEquals(ItemCategory.PANTRY, vm.uiState.value.itemCategory)
    assertFalse(vm.uiState.value.itemCategoryExplicit)
  }

  @Test
  fun successfulBarcodeLookupSuggestsACategoryForTheProductName() = runTest {
    val barcode = "4006381333931"
    catalogResult = Found(ProductDetails(barcode, "chips salee", "Snack Co"))
    val vm = categoryViewModel()
    vm.openAddItemDialog(fromAddButton = AddItemMethod.BARCODE)

    vm.confirmBarcodeValue(barcode)

    assertEquals("chips salee — Snack Co", vm.uiState.value.itemName)
    assertEquals(ItemCategory.PANTRY, vm.uiState.value.itemCategory)
    assertFalse(vm.uiState.value.itemCategoryExplicit)
  }

  @Test
  fun successfulBarcodeLookupPreservesAnExplicitNoCategory() = runTest {
    val barcode = "4006381333931"
    catalogResult = Found(ProductDetails(barcode, "chips salee", null))
    val vm = categoryViewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateCategory(null)

    vm.confirmBarcodeValue(barcode)

    assertEquals("chips salee", vm.uiState.value.itemName)
    assertNull(vm.uiState.value.itemCategory)
    assertTrue(vm.uiState.value.itemCategoryExplicit)
  }

  @Test
  fun unknownAmbiguousAndUncategorizedNamesClearAnAutomaticSuggestion() = runTest {
    val vm = categoryViewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)

    for (name in listOf("plat inconnu", "beurre", "avoine", "")) {
      vm.updateName("chips salee")
      assertEquals(ItemCategory.PANTRY, vm.uiState.value.itemCategory)
      vm.updateName(name)
      assertNull(vm.uiState.value.itemCategory)
    }
  }

  @Test
  fun pickingTheSuggestedCategoryMakesItAnExplicitChoice() = runTest {
    val vm = categoryViewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("chips salee")
    vm.updateCategory(ItemCategory.PANTRY)

    vm.updateName("beurre doux")

    assertEquals(ItemCategory.PANTRY, vm.uiState.value.itemCategory)
  }

  @Test
  fun explicitlyPickingNoCategorySurvivesRenameAndSave() = runTest {
    val vm = categoryViewModel()
    runCurrent()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateCategory(null)
    vm.updateName("chips salee")
    assertNull(vm.uiState.value.itemCategory)
    vm.saveItem()
    runCurrent()

    assertNull(repository.addedItems.single().category)
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("chips salee")
    assertEquals(ItemCategory.PANTRY, vm.uiState.value.itemCategory)
  }

  @Test
  fun dismissingTheFormClearsItsExplicitCategoryChoice() = runTest {
    val vm = categoryViewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("chips salee")
    vm.updateCategory(ItemCategory.FRUITS)
    vm.updateName("beurre doux")
    assertEquals(ItemCategory.FRUITS, vm.uiState.value.itemCategory)
    vm.dismissAddItemDialog()

    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("beurre doux")
    assertEquals(ItemCategory.DAIRY, vm.uiState.value.itemCategory)
  }

  @Test
  fun renamingExistingItemsPreservesBothPrefilledAndMissingCategories() = runTest {
    val vm = categoryViewModel()
    repository.emitItems(listOf(milk.copy(category = ItemCategory.DAIRY), bread))
    runCurrent()

    vm.openEditItemDialog(milk.id)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    vm.updateName("chips salee")
    assertEquals("chips salee", vm.uiState.value.itemName)
    assertEquals(ItemCategory.DAIRY, vm.uiState.value.itemCategory)
    vm.dismissAddItemDialog()

    vm.openEditItemDialog(bread.id)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    vm.updateName("chips salee")
    assertEquals("chips salee", vm.uiState.value.itemName)
    assertNull(vm.uiState.value.itemCategory)
  }

  private fun categoryViewModel(): FridgeViewModel {
    val catalog =
        FoodCatalog.fromJson(
            """
            {"foods": [
              {"ingredientKey": "chips", "fridgeAliases": ["chips salée"], "category": "PANTRY"},
              {"ingredientKey": "butter", "fridgeAliases": ["beurre doux", "beurre"], "category": "DAIRY"},
              {"ingredientKey": "salted", "fridgeAliases": ["beurre"], "category": "DAIRY"},
              {"ingredientKey": "oats", "fridgeAliases": ["avoine"]}
            ]}
            """
                .trimIndent())
    return viewModel(categorySuggester = catalog)
  }

  @Test
  fun omittedCategoryAndExpirationAreNull() = runTest {
    val viewModel = viewModel(foodCatalog = expiryCatalog)
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Bread")
    viewModel.updateCategory(null)
    viewModel.updateExpirationDate(" ")
    viewModel.saveItem()
    runCurrent()

    assertNull(repository.addedItems.single().category)
    assertNull(repository.addedItems.single().expirationDate)
    assertEquals("Bread", viewModel.uiState.value.items.single().name)
  }

  @Test
  fun blankNameDoesNotWrite() = runTest {
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName(" \t ")
    viewModel.saveItem()
    runCurrent()

    assertTrue(imageRepository.titles.isEmpty())
    assertEquals(FridgeFormError.NAME_REQUIRED, viewModel.uiState.value.formError)
    assertTrue(repository.addedItems.isEmpty())
    assertTrue(viewModel.uiState.value.isAddItemDialogOpen)
  }

  @Test
  fun invalidDateFormatsAndImpossibleDatesDoNotWrite() = runTest {
    val viewModel = viewModel(foodCatalog = expiryCatalog)
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Saumon")
    listOf("2026-02-30", "2026-13-01", "2026-2-01", "12/10/2026", "not a date").forEach { date ->
      viewModel.updateExpirationDate(date)
      viewModel.saveItem()
      runCurrent()
      assertEquals(FridgeFormError.INVALID_EXPIRATION_DATE, viewModel.uiState.value.formError)
    }
    assertTrue(repository.addedItems.isEmpty())
    assertTrue(imageRepository.titles.isEmpty())
  }

  @Test
  fun explicitPastLeapDateTakesPriorityOverCatalogDefault() = runTest {
    val viewModel = viewModel(foodCatalog = expiryCatalog)
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Saumon")
    viewModel.updateExpirationDate("2024-02-29")
    viewModel.saveItem()
    runCurrent()

    assertEquals(
        ExpirationDates.toDate(LocalDate.of(2024, 2, 29)),
        repository.addedItems.single().expirationDate)
  }

  @Test
  fun unknownAndAmbiguousNamesCreateItemsWithoutAnExpiryDate() = runTest {
    val vm = viewModel(foodCatalog = expiryCatalog)
    for (name in listOf("Unknown", "Fish")) {
      vm.openAddItemDialog(AddItemMethod.MANUAL)
      vm.updateName(name)
      vm.saveItem()
    }
    assertEquals(listOf(null, null), repository.addedItems.map { it.expirationDate })
  }

  @Test
  fun clearingAnExistingExpiryDoesNotApplyTheCatalogDefault() = runTest {
    val salmon = milk.copy(name = "Saumon", expirationDate = ExpirationDates.toDate(STATUS_TODAY))
    val vm = viewModel(foodCatalog = expiryCatalog)
    repository.emitItems(listOf(salmon))
    runCurrent()
    vm.openEditItemDialog(salmon.id)
    vm.updateExpirationDate("")
    vm.saveItem()
    runCurrent()

    assertEquals(salmon.copy(expirationDate = null), vm.uiState.value.items.single())
    assertTrue(repository.addedItems.isEmpty())
  }

  @Test
  fun queuedExpiryKeepsTheOriginalDayAndUsesStandardFridgeRules() = runTest {
    var today = LocalDate.of(2026, 12, 31)
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.addConfirmation = confirmation
    val vm = viewModel(foodCatalog = expiryCatalog, today = { today })
    val expected = ExpirationDates.toDate(LocalDate.of(2027, 1, 1))
    val explicit = milk.copy(expirationDate = expected)
    val later = bread.copy(expirationDate = ExpirationDates.toDate(LocalDate.of(2027, 1, 3)))
    repository.emitItems(listOf(later, explicit))
    backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.visibleItems.collect() }
    runCurrent()

    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("  Saumon ")
    vm.saveItem()
    runCurrent()

    val added = repository.addedItems.single()
    val pending = vm.uiState.value.items.single { it.name == "Saumon" }
    assertEquals("Saumon", added.name)
    assertEquals(expected, added.expirationDate)
    assertEquals("01/01/2027", ExpirationDates.formatCompact(checkNotNull(pending.expirationDate)))
    assertEquals(listOf(explicit, pending, later), vm.visibleItems.value)
    assertEquals(
        listOf(explicit, pending),
        ExpirationSummary.of(listOf(explicit, pending), today, ExpirationPreferences())
            .expiringSoon)
    assertFalse(confirmation.isCompleted)

    today = today.plusDays(1)
    confirmation.complete(Result.success(Unit))
    runCurrent()

    val confirmed = vm.uiState.value.items.single { it.id == pending.id }
    assertEquals(expected, confirmed.expirationDate)
    assertEquals(1, repository.addedItems.size)
    assertEquals(
        listOf(explicit, confirmed),
        ExpirationSummary.of(listOf(explicit, confirmed), today, ExpirationPreferences()).expired)
  }

  @Test
  fun cancelClearsTheDraftWithoutWriting() = runTest {
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.updateCategory(ItemCategory.DAIRY)
    viewModel.updateExpirationDate("2026-10-12")
    viewModel.dismissAddItemDialog()

    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertEquals("", viewModel.uiState.value.itemName)
    assertNull(viewModel.uiState.value.itemCategory)
    assertEquals("", viewModel.uiState.value.expirationDateInput)
    assertTrue(repository.addedItems.isEmpty())
  }

  @Test
  fun addQuantityDefaultsToOneAndCancelResetsTheDraft() = runTest {
    val vm = viewModel()
    runCurrent()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    assertEquals("1", vm.uiState.value.itemQuantity)
    vm.updateQuantity("4")
    vm.dismissAddItemDialog()
    assertTrue(repository.addedItems.isEmpty())
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    assertEquals("1", vm.uiState.value.itemQuantity)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    assertEquals(1, repository.addedItems.single().quantity)
    assertEquals(1, vm.uiState.value.items.single().quantity)
    assertEquals("1", vm.uiState.value.itemQuantity)
  }

  @Test
  fun addSavesPositiveTrimmedAndMaximumQuantities() = runTest {
    val vm = viewModel()
    runCurrent()
    listOf("2", " 12 ", ItemQuantity.MAX.toString()).forEach { input ->
      vm.openAddItemDialog(AddItemMethod.MANUAL)
      assertEquals("1", vm.uiState.value.itemQuantity)
      vm.updateName("Milk")
      vm.updateQuantity(input)
      vm.saveItem()
      runCurrent()
      assertEquals(input.trim().toInt(), repository.addedItems.last().quantity)
      assertEquals(input.trim().toInt(), vm.uiState.value.items.last().quantity)
      assertFalse(vm.uiState.value.isAddItemDialogOpen)
      assertEquals("1", vm.uiState.value.itemQuantity)
    }
    assertEquals(3, repository.addedItems.size)
  }

  @Test
  fun invalidAddQuantitiesKeepTheDraftWithoutSubmitting() = runTest {
    val vm = viewModel()
    runCurrent()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    listOf("", " ", "abc", "1.5", "0", "-1", "10000", "2147483648", "999999999999999999999")
        .forEach { input ->
          vm.updateQuantity(input)
          assertNull(vm.uiState.value.formError)
          vm.saveItem()
          runCurrent()
          assertEquals(FridgeFormError.INVALID_QUANTITY, vm.uiState.value.formError)
          assertEquals(
              input.limitedTo(ItemQuantity.MAX_INPUT_LENGTH), vm.uiState.value.itemQuantity)
          assertTrue(vm.uiState.value.isAddItemDialogOpen)
          assertFalse(vm.uiState.value.isSaving)
          assertTrue(repository.addedItems.isEmpty())
          assertTrue(vm.uiState.value.items.isEmpty())
        }
  }

  @Test
  fun failedSaveKeepsTheDraftAndCanBeRetried() = runTest {
    repository.returnNullOnAdd = true
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.updateQuantity("3")
    viewModel.saveItem()
    runCurrent()

    assertEquals(FridgeFormError.SAVE_FAILED, viewModel.uiState.value.formError)
    assertTrue(viewModel.uiState.value.items.isEmpty())
    assertTrue(viewModel.uiState.value.isAddItemDialogOpen)
    assertEquals("Milk", viewModel.uiState.value.itemName)
    assertFalse(viewModel.uiState.value.isSaving)
    assertEquals("3", viewModel.uiState.value.itemQuantity)
    assertEquals(3, repository.addedItems.single().quantity)

    repository.returnNullOnAdd = false
    viewModel.saveItem()
    runCurrent()
    assertEquals(1, viewModel.uiState.value.items.size)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertEquals(listOf(3, 3), repository.addedItems.map { it.quantity })
    assertEquals(3, viewModel.uiState.value.items.single().quantity)
    assertEquals("1", viewModel.uiState.value.itemQuantity)
  }

  @Test
  fun thrownWriteFailureIsReportedWithoutAddingAnItem() = runTest {
    repository.addFailure = IOException("Write failed")
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.updateQuantity("5")
    viewModel.saveItem()
    runCurrent()

    assertEquals(FridgeFormError.SAVE_FAILED, viewModel.uiState.value.formError)
    assertTrue(viewModel.uiState.value.items.isEmpty())
    assertEquals("Milk", viewModel.uiState.value.itemName)
    assertFalse(viewModel.uiState.value.isSaving)
    assertEquals("5", viewModel.uiState.value.itemQuantity)
    assertTrue(viewModel.uiState.value.isAddItemDialogOpen)
    repository.addFailure = null
    viewModel.saveItem()
    runCurrent()
    assertEquals(listOf(5, 5), repository.addedItems.map { it.quantity })
    assertEquals(5, viewModel.uiState.value.items.single().quantity)
  }

  @Test
  fun aSecondSaveAfterTheFormClosedWritesNothing() = runTest {
    repository.addConfirmation = CompletableDeferred()
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.updateQuantity("6")
    viewModel.saveItem()
    viewModel.saveItem()
    runCurrent()

    assertEquals(1, repository.addedItems.size)
    assertEquals(6, repository.addedItems.single().quantity)
    assertFalse(viewModel.uiState.value.isSaving)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertEquals(1, viewModel.uiState.value.items.size)
  }

  @Test
  fun inventoryUpdatesPreserveAnOpenDraft() = runTest {
    val viewModel = viewModel()
    runCurrent()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    val incoming =
        Item(id = "incoming", name = "Bread", ownerId = "test-user", householdId = "test-household")
    repository.emitItems(listOf(incoming))
    runCurrent()

    assertEquals(listOf(incoming), viewModel.uiState.value.items)
    assertEquals("Milk", viewModel.uiState.value.itemName)
    assertTrue(viewModel.uiState.value.isAddItemDialogOpen)
  }

  @Test
  fun readFailuresAreReported() = runTest {
    repository.readFailure = IOException("Read failed")
    val viewModel = viewModel()
    runCurrent()

    assertTrue(viewModel.uiState.value.loadFailed)
    assertFalse(viewModel.uiState.value.isLoading)
  }

  @Test
  fun permissionDenialClearsDisplayedItemsAndRevokesPhotoAccess() = runTest {
    val denyAccess = CompletableDeferred<Unit>()
    val items =
        object : ItemRepository by repository {
          override fun getFridgeItems(householdId: String, userId: String): Flow<List<Item>> =
              flow {
                emit(listOf(milk))
                denyAccess.await()
                throw FridgeAccessDeniedException()
              }
        }
    val cache =
        object : FridgeImageCacheSession {
          override val isActive = MutableStateFlow(true)

          override val imageLoader: ImageLoader
            get() = error("Unexpected image loader")

          override fun withCache(request: ImageRequest): ImageRequest = error("Unexpected request")

          override suspend fun revoke() {
            isActive.value = false
          }
        }
    val viewModel = viewModel(items = items, photoCache = cache)
    runCurrent()
    assertEquals(listOf(milk), viewModel.screenState.value.visibleItems)

    denyAccess.complete(Unit)
    runCurrent()

    val screenState = viewModel.screenState.value
    assertTrue(screenState.uiState.loadFailed)
    assertTrue(screenState.uiState.items.isEmpty())
    assertTrue(screenState.visibleItems.isEmpty())
    assertFalse(cache.isActive.value)
  }

  @Test
  fun sortsSharedItemsByExpirationWithUndatedItemsLast() = runTest {
    val viewModel = viewModel()
    val collection =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          viewModel.visibleItems.collect()
        }
    val later = item("later", expirationDate = Date(2_000))
    val undated = item("undated")
    val sooner = item("sooner", expirationDate = Date(1_000))
    repository.emitItems(listOf(later, undated, sooner))
    runCurrent()

    assertEquals(listOf(sooner, later, undated), viewModel.visibleItems.value)
    collection.cancel()
  }

  @Test
  fun sortsItemsByNameWithoutCaseSensitivity() = runTest {
    val viewModel = viewModel()
    val collection =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          viewModel.visibleItems.collect()
        }
    val banana = item("banana", name = "banana")
    val apple = item("apple", name = "Apple")
    val carrot = item("carrot", name = "carrot")
    repository.emitItems(listOf(banana, carrot, apple))
    viewModel.setSortOrder(FridgeSortOrder.NAME)
    runCurrent()

    assertEquals(listOf(apple, banana, carrot), viewModel.visibleItems.value)
    collection.cancel()
  }

  @Test
  fun nameSearchCombinesWithExistingFiltersAndSort() = runTest {
    val viewModel = viewModel()
    val oat = item("oat", name = "Oat milk", category = ItemCategory.DAIRY)
    val almond = item("almond", name = "Almond Milk", category = ItemCategory.DAIRY)
    val yogurt = item("yogurt", name = "Yogurt", category = ItemCategory.DAIRY)
    val carton = item("carton", name = "Milk carton", category = ItemCategory.OTHER)
    val otherOwnersMilk =
        item("whole", name = "Whole milk", category = ItemCategory.DAIRY, ownerId = "other")
    val eaten = oat.copy(id = "eaten", status = ItemStatus.EATEN)
    repository.emitItems(listOf(oat, carton, almond, yogurt, otherOwnersMilk, eaten))
    viewModel.setSortOrder(FridgeSortOrder.NAME)
    viewModel.setCategoryFilter(ItemCategory.DAIRY)
    viewModel.setOwnerFilter(oat.ownerId)
    viewModel.setNameQuery("  MiLK ")
    runCurrent()

    assertEquals(listOf(almond, oat), viewModel.visibleItems.value)

    viewModel.setNameQuery("bread")
    runCurrent()
    assertEquals(emptyList<Item>(), viewModel.visibleItems.value)

    viewModel.setNameQuery("")
    runCurrent()
    assertEquals(listOf(almond, oat, yogurt), viewModel.visibleItems.value)
  }

  @Test
  fun nameSearchIgnoresAccentsInBothInventoryNamesAndQueries() = runTest {
    val viewModel = viewModel()
    val cream = item("cream", name = "Crème fraîche")
    val coffee = item("coffee", name = "Cafe")
    repository.emitItems(listOf(cream, coffee))

    viewModel.setNameQuery("  CREME FRAICHE  ")
    runCurrent()
    assertEquals(listOf(cream), viewModel.visibleItems.value)

    viewModel.setNameQuery("Café")
    runCurrent()
    assertEquals(listOf(coffee), viewModel.visibleItems.value)
  }

  @Test
  fun itemsWithoutACategoryOnlyShowUnderAllWhileOtherHasItsOwnFilter() = runTest {
    val viewModel = viewModel()
    val collection =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          viewModel.visibleItems.collect()
        }
    val milk = item("milk", category = ItemCategory.DAIRY)
    val misc = item("misc", category = ItemCategory.OTHER)
    val plain = item("plain")
    repository.emitItems(listOf(milk, misc, plain))
    viewModel.setCategoryFilter(ItemCategory.DAIRY)
    runCurrent()
    assertEquals(listOf(milk), viewModel.visibleItems.value)

    viewModel.setCategoryFilter(ItemCategory.OTHER)
    runCurrent()
    assertEquals(listOf(misc), viewModel.visibleItems.value)

    viewModel.setCategoryFilter(null)
    runCurrent()
    assertNull(viewModel.selectedCategory.value)
    assertEquals(listOf(milk, misc, plain), viewModel.visibleItems.value)
    collection.cancel()
  }

  @Test
  fun addFormDefaultsToNoCategoryAndSavesThePickedOne() = runTest {
    val vm = viewModel()
    runCurrent()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    assertNull(vm.uiState.value.itemCategory)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    assertNull(repository.addedItems.single().category)

    vm.openAddItemDialog(AddItemMethod.MANUAL)
    assertNull(vm.uiState.value.itemCategory)
    vm.updateName("Apple")
    vm.updateCategory(ItemCategory.FRUITS)
    vm.saveItem()
    runCurrent()
    assertEquals(ItemCategory.FRUITS, repository.addedItems.last().category)
  }

  @Test
  fun editSavesTheCategoryOnlyWhenTheUserChangesIt() = runTest {
    repository.emitItems(listOf(milk.copy(category = ItemCategory.OTHER)))
    val vm = viewModel()
    runCurrent()

    vm.openEditItemDialog(milk.id)
    assertEquals(ItemCategory.OTHER, vm.uiState.value.itemCategory)
    vm.updateName("Oat milk")
    vm.saveItem()
    runCurrent()
    // Untouched, so an older free-text category read as Other is not overwritten.
    assertEquals(FieldEdit.Unchanged, repository.edits.last().second.category)

    vm.openEditItemDialog(milk.id)
    vm.updateCategory(ItemCategory.DAIRY)
    vm.saveItem()
    runCurrent()
    assertEquals(FieldEdit.Changed(ItemCategory.DAIRY), repository.edits.last().second.category)

    vm.openEditItemDialog(milk.id)
    vm.updateCategory(null)
    vm.saveItem()
    runCurrent()
    assertEquals(FieldEdit.Changed(null), repository.edits.last().second.category)
  }

  @Test
  fun editWithNothingChangedSendsNothingAndClosesTheDialog() = runTest {
    repository.emitItems(listOf(milk))
    val vm = viewModel()
    runCurrent()

    vm.openEditItemDialog(milk.id)
    vm.saveItem()
    runCurrent()

    assertTrue(repository.edits.isEmpty())
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    assertNull(vm.uiState.value.editingItemId)
    assertNull(vm.uiState.value.formError)
  }

  @Test
  fun untouchedEditFormOnAnItemThatVanishedClosesSilentlyAndSendsNothing() = runTest {
    for (vanished in listOf(emptyList(), listOf(milk.copy(status = ItemStatus.EATEN)))) {
      repository.emitItems(listOf(milk))
      val vm = viewModel()
      runCurrent()
      vm.openEditItemDialog(milk.id)
      repository.emitItems(vanished)
      runCurrent()

      vm.saveItem()
      runCurrent()

      assertTrue(repository.edits.isEmpty())
      assertFalse(vm.uiState.value.isAddItemDialogOpen)
      assertNull(vm.uiState.value.formError)
    }
  }

  @Test
  fun editSendsOnlyTheFieldsTheUserChanged() = runTest {
    repository.emitItems(listOf(milk))
    val vm = viewModel()
    runCurrent()

    vm.openEditItemDialog(milk.id)
    vm.updateQuantity("5")
    vm.saveItem()
    runCurrent()

    assertEquals(ItemEdit(quantity = FieldEdit.Changed(5)), repository.edits.single().second)
  }

  @Test
  fun combinesOwnerAndCategoryFiltersAndReactsToInventoryChanges() = runTest {
    val viewModel = viewModel()
    val collection =
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
          viewModel.visibleItems.collect()
        }
    val matching = item("matching", category = ItemCategory.DAIRY, ownerId = "owner-1")
    val otherOwner = item("other-owner", category = ItemCategory.DAIRY, ownerId = "owner-2")
    val otherCategory = item("other-category", category = ItemCategory.FRUITS, ownerId = "owner-1")
    repository.emitItems(listOf(matching, otherOwner, otherCategory))
    viewModel.setCategoryFilter(ItemCategory.DAIRY)
    viewModel.setOwnerFilter("owner-1")
    runCurrent()

    assertEquals(listOf(matching), viewModel.visibleItems.value)

    val anotherMatch = item("another-match", category = ItemCategory.DAIRY, ownerId = "owner-1")
    repository.emitItems(listOf(matching, otherOwner, otherCategory, anotherMatch))
    runCurrent()
    assertEquals(listOf(matching, anotherMatch), viewModel.visibleItems.value)
    collection.cancel()
  }

  @Test
  fun remoteImageAndAllCreditsArePassedToTheRepository() = runTest {
    val searchGate = CompletableDeferred<Unit>()
    imageRepository.gate = searchGate
    imageRepository.result = FoodImageSearchResult.Found(remoteImage())
    val viewModel = viewModel()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("  Milk  ")
    viewModel.saveItem()
    runCurrent()

    assertEquals(1, repository.addedItems.size)
    assertNull(repository.addedItems.single().image)
    assertNull(viewModel.uiState.value.items.single().image)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertFalse(viewModel.uiState.value.isSaving)
    assertTrue(repository.imageUpdates.isEmpty())
    searchGate.complete(Unit)
    runCurrent()

    val expected =
        ItemImage(
            origin = ItemImageOrigin.REMOTE_IMAGE,
            reference = "https://images.example.org/milk.jpg",
            author = "Jane Doe",
            sourceName = "Photo library",
            sourceUrl = "https://example.org/photos/42",
            title = "Fresh milk",
            license = "by",
            licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
            licenseVersion = "4.0",
            authorUrl = "https://example.org/jane")
    assertEquals(listOf("Milk"), imageRepository.titles)
    assertEquals(listOf(Triple("item-1", "Milk", expected)), repository.imageUpdates)
    assertEquals(expected, viewModel.uiState.value.items.single().image)
    assertFalse(viewModel.uiState.value.isSaving)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertNull(viewModel.uiState.value.formError)
  }

  @Test
  fun noImageResultStillSavesTheItemWithoutAnImage() = runTest {
    assertSavesWithoutImage(expectedAttempts = IMAGE_LOOKUP_MAX_ATTEMPTS)
  }

  @Test
  fun networkFailureResultStillSavesTheItemWithoutAnImage() = runTest {
    imageRepository.result = FoodImageSearchResult.Failure(FoodImageSearchResult.Reason.NETWORK)
    assertSavesWithoutImage(expectedAttempts = IMAGE_LOOKUP_MAX_ATTEMPTS)
  }

  @Test
  fun thrownLookupFailureStillSavesTheItemWithoutAnImage() = runTest {
    imageRepository.failure = IOException("Lookup failed")
    assertSavesWithoutImage(expectedAttempts = IMAGE_LOOKUP_MAX_ATTEMPTS)
  }

  private fun TestScope.assertSavesWithoutImage(expectedAttempts: Int = 1) {
    val viewModel = viewModel()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.saveItem()
    runCurrent()
    if (expectedAttempts > 1) {
      advanceTimeBy(IMAGE_LOOKUP_RETRY_DELAY_MS * (expectedAttempts - 1))
      runCurrent()
    }

    assertEquals(List(expectedAttempts) { "Milk" }, imageRepository.titles)
    assertNull(repository.addedItems.single().image)
    assertTrue(repository.imageUpdates.isEmpty())
    assertEquals("Milk", viewModel.uiState.value.items.single().name)
    assertFalse(viewModel.uiState.value.isSaving)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    assertNull(viewModel.uiState.value.formError)
  }

  @Test
  fun lookupDeadlineKeepsSavedPlaceholderAndIgnoresLateResult() = runTest {
    val gate = CompletableDeferred<Unit>()
    imageRepository.gate = gate
    imageRepository.result = FoodImageSearchResult.Found(remoteImage())
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    advanceTimeBy(IMAGE_LOOKUP_TIMEOUT_MS - 1)
    assertEquals(1, repository.addedItems.size)
    assertFalse(vm.uiState.value.isSaving)
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    assertNull(vm.uiState.value.items.single().image)

    advanceTimeBy(1)
    runCurrent()
    assertTrue(imageRepository.cancelled)
    assertEquals(1, repository.addedItems.size)
    assertFalse(vm.uiState.value.isSaving)
    // Exhaust the bounded retries before releasing an obsolete response.
    advanceTimeBy(
        (IMAGE_LOOKUP_MAX_ATTEMPTS - 1) * (IMAGE_LOOKUP_RETRY_DELAY_MS + IMAGE_LOOKUP_TIMEOUT_MS))
    runCurrent()
    assertNull(repository.addedItems.single().image)
    assertEquals("Milk", vm.uiState.value.items.single().name)
    assertFalse(vm.uiState.value.isSaving)
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    assertNull(vm.uiState.value.formError)

    gate.complete(Unit)
    runCurrent()
    assertEquals(1, repository.addedItems.size)
    assertNull(vm.uiState.value.items.single().image)
    assertTrue(repository.imageUpdates.isEmpty())
  }

  @Test
  fun transientLookupFailureIsRetriedAfterCreationAndEventuallyUpdatesTheImage() = runTest {
    imageRepository.result = FoodImageSearchResult.Failure(FoodImageSearchResult.Reason.HTTP, 504)
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("tacos")
    vm.saveItem()
    runCurrent()
    assertEquals(1, repository.addedItems.size)
    assertNull(vm.uiState.value.items.single().image)
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    assertFalse(vm.uiState.value.isSaving)

    imageRepository.result = FoodImageSearchResult.Found(remoteImage())
    advanceTimeBy(IMAGE_LOOKUP_RETRY_DELAY_MS)
    runCurrent()
    assertEquals(listOf("tacos", "tacos"), imageRepository.titles)
    assertEquals(1, repository.addedItems.size)
    assertEquals(remoteImage().url, vm.uiState.value.items.single().image?.reference)
    assertEquals(1, repository.imageUpdates.size)
    assertNull(vm.uiState.value.formError)
  }

  @Test
  fun clearingSessionDuringRetryDelayPreventsAnyFurtherLookupOrWrite() = runTest {
    imageRepository.result = FoodImageSearchResult.Failure(FoodImageSearchResult.Reason.NETWORK)
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("tacos")
    vm.saveItem()
    runCurrent()
    assertEquals(listOf("tacos"), imageRepository.titles)
    viewModelStore.clear()
    imageRepository.result = FoodImageSearchResult.Found(remoteImage())
    advanceTimeBy(IMAGE_LOOKUP_RETRY_DELAY_MS * IMAGE_LOOKUP_MAX_ATTEMPTS)
    runCurrent()
    assertEquals(listOf("tacos"), imageRepository.titles)
    assertEquals(1, repository.addedItems.size)
    assertTrue(repository.imageUpdates.isEmpty())
  }

  @Test
  fun creationNeverWaitsForTheServerAndLookupStartsOnlyAfterConfirmation() = runTest {
    val searchGate = CompletableDeferred<Unit>()
    val saveGate = CompletableDeferred<Result<Unit>>()
    imageRepository.gate = searchGate
    imageRepository.result = FoodImageSearchResult.Found(remoteImage())
    repository.addConfirmation = saveGate
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    advanceTimeBy(IMAGE_LOOKUP_TIMEOUT_MS * 2)
    runCurrent()
    assertFalse(vm.uiState.value.isAddItemDialogOpen)
    assertFalse(vm.uiState.value.isSaving)
    assertEquals(1, vm.uiState.value.items.size)
    assertTrue(imageRepository.titles.isEmpty())
    assertFalse(imageRepository.cancelled)
    saveGate.complete(Result.success(Unit))
    runCurrent()
    assertEquals(listOf("Milk"), imageRepository.titles)
    assertNull(vm.uiState.value.items.single().image)
    searchGate.complete(Unit)
    runCurrent()
    assertEquals(remoteImage().url, vm.uiState.value.items.single().image?.reference)
    assertNull(vm.uiState.value.formError)
  }

  @Test
  fun refusedCreationsShareOneNoticeThatARefusedEditCannotReplace() = runTest {
    val vm = loaded(milk)
    val refusals = List(2) { CompletableDeferred<Result<Unit>>() }
    val edit = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = edit
    vm.openEditItemDialog(milk.id)
    vm.updateName("Cheese")
    vm.saveItem()
    runCurrent()
    refusals.forEachIndexed { index, refusal ->
      repository.addConfirmation = refusal
      vm.openAddItemDialog(AddItemMethod.MANUAL)
      vm.updateName(listOf("Bread", "Eggs")[index])
      vm.saveItem()
      runCurrent()
    }

    refusals[0].complete(Result.failure(IOException("PERMISSION_DENIED")))
    runCurrent()
    val first = vm.uiState.value.creationSyncError!!
    edit.complete(Result.failure(IOException("PERMISSION_DENIED")))
    refusals[1].complete(Result.failure(IOException("PERMISSION_DENIED")))
    runCurrent()

    assertEquals("Bread, Eggs", vm.uiState.value.creationSyncError?.itemNames)
    assertEquals(listOf("Cheese"), vm.uiState.value.refusalNotices.single().itemNames)
    vm.dismissCreationSyncError(first)
    assertEquals("Bread, Eggs", vm.uiState.value.creationSyncError?.itemNames)
    vm.dismissCreationSyncError(vm.uiState.value.creationSyncError!!)
    assertNull(vm.uiState.value.creationSyncError)
    assertEquals(listOf("Cheese"), vm.uiState.value.refusalNotices.single().itemNames)
  }

  @Test
  fun lookupCancellationDoesNotUndoCreationOrReportASaveError() = runTest {
    val cancellation = CancellationException("Lookup cancelled")
    val gate = CompletableDeferred<Unit>()
    imageRepository.gate = gate
    imageRepository.failure = cancellation
    val viewModel = viewModel()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.saveItem()
    runCurrent()
    val imageJob = viewModel.viewModelScope.coroutineContext.job.children.last()
    var completionCause: Throwable? = null
    imageJob.invokeOnCompletion { completionCause = it }
    gate.complete(Unit)
    runCurrent()

    assertTrue(imageJob.isCancelled)
    // Crossing the timeout coroutine can copy the exception to recover its stack trace.
    assertTrue(completionCause is CancellationException)
    assertEquals(cancellation.message, completionCause?.message)
    assertTrue(generateSequence(completionCause) { it.cause }.any { it === cancellation })
    assertEquals(1, repository.addedItems.size)
    assertNull(viewModel.uiState.value.items.single().image)
    assertTrue(repository.imageUpdates.isEmpty())
    assertNull(viewModel.uiState.value.formError)
    assertFalse(viewModel.uiState.value.isSaving)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
  }

  @Test
  fun clearingViewModelCancelsPendingLookupAndKeepsCreatedItem() = runTest {
    val gate = CompletableDeferred<Unit>()
    imageRepository.gate = gate
    val viewModel = viewModel()
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    viewModel.saveItem()
    runCurrent()
    assertEquals(listOf("Milk"), imageRepository.titles)
    assertFalse(viewModel.uiState.value.isSaving)
    assertEquals(1, repository.addedItems.size)

    viewModelStore.clear()
    runCurrent()
    advanceTimeBy(IMAGE_LOOKUP_TIMEOUT_MS)
    runCurrent()
    assertTrue(imageRepository.cancelled)
    gate.complete(Unit)
    runCurrent()

    assertEquals(1, repository.addedItems.size)
    assertTrue(repository.imageUpdates.isEmpty())
    assertFalse(viewModel.uiState.value.isSaving)
    assertNull(viewModel.uiState.value.formError)
  }

  @Test
  fun confirmedImageWriteDoesNotChangeUiUntilInventoryEmitsIt() = runTest {
    var imageWriteCalled = false
    val delayedInventory =
        object : ItemRepository by repository {
          override suspend fun updateItemImageIfAbsent(
              itemId: String,
              expectedName: String?,
              image: ItemImage
          ): ItemImageUpdateResult {
            imageWriteCalled = true
            return ItemImageUpdateResult.Updated
          }
        }
    imageRepository.result = FoodImageSearchResult.Found(remoteImage())
    val vm =
        FridgeViewModel(
            delayedInventory,
            RefusedWriteExplainer(delayedInventory, REFUSAL_READ_TIMEOUT_MS),
            "test-user",
            "test-household",
            imageSelector,
            barcodeScanner,
            productCatalogRepository,
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
    viewModelStore.put("fridge", vm)
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    val saved = vm.uiState.value.items.single()
    assertTrue(imageWriteCalled)
    assertNull(saved.image)
    val image = ItemImage.fromSelection(FoodImageSelection.RemoteImage(remoteImage()))
    repository.emitItems(listOf(saved.copy(image = image)))
    runCurrent()
    assertEquals(image, vm.uiState.value.items.single().image)
  }

  @Test
  fun failedCreationNeverStartsAnImageLookup() = runTest {
    repository.returnNullOnAdd = true
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    assertTrue(imageRepository.titles.isEmpty())
    assertTrue(repository.imageUpdates.isEmpty())
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    assertEquals(FridgeFormError.SAVE_FAILED, vm.uiState.value.formError)
  }

  @Test
  fun imageWriteFailureLeavesPlaceholderAndDoesNotDisturbANewDraft() = runTest {
    val gate = CompletableDeferred<Unit>()
    imageRepository.gate = gate
    imageRepository.result = FoodImageSearchResult.Found(remoteImage())
    repository.imageUpdateFailure = IOException("Image write denied")
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("New draft")
    gate.complete(Unit)
    runCurrent()
    assertEquals(1, repository.addedItems.size)
    assertNull(vm.uiState.value.items.single().image)
    assertEquals("New draft", vm.uiState.value.itemName)
    assertTrue(vm.uiState.value.isAddItemDialogOpen)
    assertNull(vm.uiState.value.formError)
  }

  @Test
  fun staleResultsUseSecureOperationWithoutRestoringDeletedOrChangedItems() = runTest {
    for (change in listOf("deleted", "renamed", "image")) {
      val gate = CompletableDeferred<Unit>()
      imageRepository.gate = gate
      imageRepository.result = FoodImageSearchResult.Found(remoteImage())
      val vm = viewModel()
      vm.openAddItemDialog(AddItemMethod.MANUAL)
      vm.updateName("Milk")
      vm.saveItem()
      runCurrent()
      val saved = vm.uiState.value.items.last()
      val current =
          when (change) {
            "deleted" -> emptyList()
            "renamed" -> listOf(saved.copy(name = "Oat milk"))
            else -> listOf(saved.copy(image = ItemImage(reference = "content://personal")))
          }
      repository.emitItems(current)
      runCurrent()
      gate.complete(Unit)
      runCurrent()
      assertEquals(current, vm.uiState.value.items)
      assertEquals(saved.id, repository.imageUpdates.last().first)
      assertEquals("Milk", repository.imageUpdates.last().second)
      assertNull(vm.uiState.value.formError)
    }
    assertEquals(3, repository.addedItems.size)
    assertEquals(3, repository.imageUpdates.size)
  }

  @Test
  fun nonCooperativeLateResultCannotWriteAfterViewModelIsCleared() = runTest {
    val gate = CompletableDeferred<Unit>()
    imageRepository.gate = gate
    imageRepository.ignoreCancellation = true
    imageRepository.result = FoodImageSearchResult.Found(remoteImage())
    val vm = viewModel()
    vm.openAddItemDialog(AddItemMethod.MANUAL)
    vm.updateName("Milk")
    vm.saveItem()
    runCurrent()
    viewModelStore.clear()
    gate.complete(Unit)
    runCurrent()
    assertEquals(1, repository.addedItems.size)
    assertTrue(repository.imageUpdates.isEmpty())
  }

  private fun remoteImage() =
      FoodImage(
          url = "https://images.example.org/milk.jpg",
          author = "Jane Doe",
          sourceName = "Photo library",
          sourceUrl = "https://example.org/photos/42",
          title = "Fresh milk",
          license = "by",
          licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
          licenseVersion = "4.0",
          authorUrl = "https://example.org/jane")

  private class FakeFoodImageRepository : FoodImageRepository {
    val titles = mutableListOf<String>()
    var result: FoodImageSearchResult = FoodImageSearchResult.NotFound
    var failure: Exception? = null
    var gate: CompletableDeferred<Unit>? = null
    var cancelled = false
    var ignoreCancellation = false

    override suspend fun searchByTitle(title: String): FoodImageSearchResult {
      titles += title
      try {
        gate?.let {
          if (ignoreCancellation) withContext(NonCancellable) { it.await() } else it.await()
        }
        failure?.let { throw it }
        return result
      } catch (exception: CancellationException) {
        cancelled = true
        throw exception
      }
    }
  }

  private class FakeBarcodeScanner : BarcodeScanner {
    var result: BarcodeScanResult = BarcodeScanResult.NotFound
    var failure: Exception? = null
    var gate: CompletableDeferred<BarcodeScanResult>? = null
    var closed = false
    val ignoreCancellationUris = mutableSetOf<String>()
    val cancelledUris = mutableListOf<String>()
    val scannedUris = mutableListOf<String>()

    override suspend fun scan(imageUri: String): BarcodeScanResult {
      scannedUris += imageUri
      try {
        gate?.let {
          return if (imageUri in ignoreCancellationUris) {
            withContext(NonCancellable) { it.await() }
          } else {
            it.await()
          }
        }
        failure?.let { throw it }
        return result
      } catch (exception: CancellationException) {
        cancelledUris += imageUri
        throw exception
      }
    }

    override fun close() {
      closed = true
    }
  }

  private class FakePendingFridgeActivityStore : PendingFridgeActivityStore {
    private val activities = mutableListOf<PendingFridgeActivity>()

    fun clear() {
      activities.clear()
    }

    var saveFailure: Exception? = null
    var listFailure: Exception? = null
    var removeFailure: Exception? = null

    override suspend fun save(activity: PendingFridgeActivity) {
      saveFailure?.let { throw it }
      activities.removeAll { it.id == activity.id }
      activities += activity
    }

    override suspend fun remove(activity: PendingFridgeActivity) {
      removeFailure?.let { throw it }
      activities.removeAll { it.id == activity.id }
    }

    override suspend fun list(
        householdId: String,
        userId: String,
    ): List<PendingFridgeActivity> {
      listFailure?.let { throw it }
      return activities.filter { it.householdId == householdId && it.userId == userId }
    }
  }

  private class RecordingChatRepository : ChatRepository {
    data class Activity(
        val householdId: String,
        val senderId: String,
        val senderName: String,
        val type: MessageType,
        val itemName: String,
        val activityId: String? = null,
    )

    val activities = mutableListOf<Activity>()
    val attempts = mutableListOf<Activity>()
    var failure: Exception? = null
    var returnNull = false
    /** When set, every send waits for it, to hold a send in flight. */
    var sendGate: CompletableDeferred<Unit>? = null
    /** When set, only the next send throws it. */
    var failNextSend: Exception? = null

    override fun observeMessages(householdId: String): Flow<List<Message>> = flowOf(emptyList())

    override suspend fun sendMessage(
        householdId: String,
        senderId: String,
        senderName: String,
        text: String
    ): QueuedChatMessage? = null

    override suspend fun sendIncident(
        householdId: String,
        senderId: String,
        senderName: String,
        description: String,
        photo: IncidentPhotoReference
    ): String? = null

    override suspend fun sendActivity(
        householdId: String,
        senderId: String,
        senderName: String,
        type: MessageType,
        itemName: String,
        itemImageUrl: String?,
        activityId: String?,
    ): String? {
      val activity = Activity(householdId, senderId, senderName, type, itemName, activityId)
      attempts += activity
      sendGate?.await()
      failNextSend?.let {
        failNextSend = null
        throw it
      }
      failure?.let { throw it }
      if (returnNull) return null
      activities += activity
      return "activity-id"
    }
  }

  private companion object {
    /** The day the expiry statuses are worked out on, so that the day limits are exact. */
    val STATUS_TODAY: LocalDate = LocalDate.of(2026, 10, 15)
  }
}

private fun item(
    id: String,
    name: String = id,
    expirationDate: Date? = null,
    category: ItemCategory? = null,
    ownerId: String = "test-user",
) =
    Item(
        id = id,
        name = name,
        ownerId = ownerId,
        householdId = "test-household",
        expirationDate = expirationDate,
        category = category,
        sharing = ItemSharing.SHARED,
    )
