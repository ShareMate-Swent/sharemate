// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.barcode.BarcodeScanResult
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemServerRead
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.ItemStatus
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusalReason
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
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

private const val USER = "owner"
private const val HOUSEHOLD = "home"

/**
 * Checks that a refused edit or status write is explained by one server read, shown in a notice per
 * reason, and that a refused creation, a stale refusal and a cleared screen never read.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FridgeRefusalExplanationTest {
  private val repository = FakeItemRepository()
  private val store = ViewModelStore()
  private val milk = Item("milk", "Milk", USER, HOUSEHOLD, sharing = ItemSharing.SHARED)
  private val bread = Item("bread", "Bread", USER, HOUSEHOLD, sharing = ItemSharing.SHARED)
  private val refusal = IOException("PERMISSION_DENIED")

  @Before
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher())
  }

  @After
  fun tearDown() {
    store.clear()
    Dispatchers.resetMain()
  }

  private fun TestScope.viewModel(): FridgeViewModel {
    val images =
        object : FoodImageRepository {
          override suspend fun searchByTitle(title: String) = FoodImageSearchResult.NotFound
        }
    return FridgeViewModel(
            repository,
            RefusedWriteExplainer(repository, REFUSAL_READ_TIMEOUT_MS),
            USER,
            HOUSEHOLD,
            FoodImageSelector(images),
            BarcodeScanner { BarcodeScanResult.NotFound },
            testProductCatalogRepository(),
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            memberNameRepository = testMemberNameRepository(),
            currentUserDisplayName = null,
            pseudoRepository = testPseudoRepository(),
        )
        .also {
          store.put("vm", it)
          runCurrent()
        }
  }

  /** Marks [item] with [status] and lets the server refuse it. */
  private fun TestScope.refuseStatus(vm: FridgeViewModel, item: Item, status: ItemStatus) {
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = confirmation
    vm.setItemStatus(item.id, status)
    runCurrent()
    confirmation.complete(Result.failure(refusal))
    runCurrent()
  }

  /** Renames [item] and lets the server refuse the edit. */
  private fun TestScope.refuseEdit(vm: FridgeViewModel, item: Item) {
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = confirmation
    vm.openEditItemDialog(item.id)
    vm.updateName("Renamed ${item.name}")
    vm.saveItem()
    runCurrent()
    confirmation.complete(Result.failure(refusal))
    runCurrent()
  }

  private fun FridgeViewModel.notices() = uiState.value.refusalNotices

  @Test
  fun aRefusedStatusWriteOnADeletedItemSaysDeleted() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverRead = ItemServerRead.Missing
    val vm = viewModel()

    refuseStatus(vm, milk, ItemStatus.EATEN)

    assertEquals(RefusalReason.DELETED, vm.notices().single().reason)
    assertEquals(listOf("Milk"), vm.notices().single().itemNames)
    assertNull(vm.uiState.value.statusError)
  }

  @Test
  fun aRefusedStatusWriteOnAnItemNoLongerSharedSaysSo() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverRead = ItemServerRead.AccessDenied
    val vm = viewModel()

    refuseStatus(vm, milk, ItemStatus.DISCARDED)

    assertEquals(RefusalReason.NO_LONGER_SHARED, vm.notices().single().reason)
  }

  @Test
  fun aRefusedStatusWriteNamesTheStatusAlreadyStored() = runTest {
    repository.emitItems(listOf(milk, bread))
    repository.serverReadsById["milk"] = ItemServerRead.Found(ItemStatus.EATEN)
    repository.serverReadsById["bread"] = ItemServerRead.Found(ItemStatus.DISCARDED)
    val vm = viewModel()

    // The same value written again and a different value are both named by the stored status.
    refuseStatus(vm, milk, ItemStatus.DISCARDED)
    refuseStatus(vm, bread, ItemStatus.DISCARDED)

    assertEquals(
        setOf(RefusalReason.ALREADY_EATEN, RefusalReason.ALREADY_DISCARDED),
        vm.notices().map { it.reason }.toSet())
    assertEquals(
        listOf("Milk"), vm.notices().single { it.reason == RefusalReason.ALREADY_EATEN }.itemNames)
  }

  @Test
  fun aRefusedStatusWriteOnAnActiveItemGivesTheGenericMessage() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverRead = ItemServerRead.Found(ItemStatus.ACTIVE)
    val vm = viewModel()

    refuseStatus(vm, milk, ItemStatus.EATEN)

    assertEquals(RefusalReason.STATUS_NOT_SYNCED, vm.notices().single().reason)
  }

  @Test
  fun aFailedReadGivesTheGenericMessageOfTheWriteAndIsNotRetried() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverRead = ItemServerRead.Failed(IOException("offline"))
    val vm = viewModel()

    refuseStatus(vm, milk, ItemStatus.EATEN)
    advanceTimeBy(REFUSAL_READ_TIMEOUT_MS * 2)
    runCurrent()

    assertEquals(RefusalReason.STATUS_NOT_SYNCED, vm.notices().single().reason)
    assertEquals(listOf("milk"), repository.serverReadItemIds)
    assertEquals(1, repository.statusChanges.size)
  }

  @Test
  fun aReadThatNeverAnswersGivesTheGenericMessageAtTheBoundAndNotBefore() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverReadGate = CompletableDeferred()
    val vm = viewModel()

    refuseStatus(vm, milk, ItemStatus.EATEN)
    advanceTimeBy(REFUSAL_READ_TIMEOUT_MS - 1)
    runCurrent()
    assertTrue(vm.notices().isEmpty())
    advanceTimeBy(1)
    runCurrent()

    assertEquals(RefusalReason.STATUS_NOT_SYNCED, vm.notices().single().reason)
    assertEquals(1, repository.serverReadItemIds.size)
  }

  @Test
  fun aConfirmedStatusWriteReadsNothingAndShowsNothing() = runTest {
    repository.emitItems(listOf(milk))
    val vm = viewModel()

    repository.statusConfirmation = CompletableDeferred(Result.success(Unit))
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()

    assertTrue(repository.serverReadItemIds.isEmpty())
    assertTrue(vm.notices().isEmpty())
  }

  @Test
  fun aSupersededStatusRefusalReadsNothingAndShowsNothing() = runTest {
    repository.emitItems(listOf(milk))
    val first = CompletableDeferred<Result<Unit>>()
    repository.statusConfirmation = first
    val vm = viewModel()
    vm.setItemStatus(milk.id, ItemStatus.EATEN)
    runCurrent()
    repository.emitItems(listOf(milk)) // The refusal rolled the card back.
    runCurrent()
    repository.statusConfirmation = CompletableDeferred()
    vm.setItemStatus(milk.id, ItemStatus.DISCARDED)
    runCurrent()

    first.complete(Result.failure(refusal))
    runCurrent()

    assertTrue(repository.serverReadItemIds.isEmpty())
    assertTrue(vm.notices().isEmpty())
  }

  @Test
  fun aStatusRefusalSupersededWhileTheReadRunsShowsNothing() = runTest {
    repository.emitItems(listOf(milk))
    val gate = CompletableDeferred<Unit>()
    repository.serverReadGate = gate
    repository.serverRead = ItemServerRead.Missing
    val vm = viewModel()
    refuseStatus(vm, milk, ItemStatus.EATEN)
    repository.emitItems(listOf(milk))
    runCurrent()
    repository.statusConfirmation = CompletableDeferred()
    vm.setItemStatus(milk.id, ItemStatus.DISCARDED)
    runCurrent()

    gate.complete(Unit)
    runCurrent()

    assertTrue(vm.notices().isEmpty())
  }

  @Test
  fun clearingTheScreenDuringTheReadShowsNothing() = runTest {
    repository.emitItems(listOf(milk))
    val gate = CompletableDeferred<Unit>()
    repository.serverReadGate = gate
    val vm = viewModel()
    refuseStatus(vm, milk, ItemStatus.EATEN)

    store.clear()
    gate.complete(Unit)
    runCurrent()

    assertTrue(vm.notices().isEmpty())
  }

  @Test
  fun aRefusedEditNamesADeletedItemOrAnItemNoLongerShared() = runTest {
    repository.emitItems(listOf(milk, bread))
    repository.serverReadsById["milk"] = ItemServerRead.Missing
    repository.serverReadsById["bread"] = ItemServerRead.AccessDenied
    val vm = viewModel()

    refuseEdit(vm, milk)
    refuseEdit(vm, bread)

    assertEquals(
        listOf("Renamed Milk"),
        vm.notices().single { it.reason == RefusalReason.DELETED }.itemNames)
    assertEquals(
        listOf("Renamed Bread"),
        vm.notices().single { it.reason == RefusalReason.NO_LONGER_SHARED }.itemNames)
  }

  @Test
  fun aRefusedEditOfAFinishedItemGivesTheGenericMessageBecauseTheRulesAcceptSuchEdits() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverRead = ItemServerRead.Found(ItemStatus.EATEN)
    val vm = viewModel()

    refuseEdit(vm, milk)

    assertEquals(RefusalReason.EDIT_NOT_SYNCED, vm.notices().single().reason)
  }

  @Test
  fun aRefusedEditWithAFailedReadGivesTheGenericMessage() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverRead = ItemServerRead.Failed(IOException("offline"))
    val vm = viewModel()

    refuseEdit(vm, milk)

    assertEquals(RefusalReason.EDIT_NOT_SYNCED, vm.notices().single().reason)
    assertEquals(listOf("milk"), repository.serverReadItemIds)
  }

  @Test
  fun aRefusedSharingChangeIsExplainedLikeAnEdit() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverRead = ItemServerRead.Missing
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = confirmation
    val vm = viewModel()
    vm.openEditItemDialog(milk.id)
    vm.updateSharing(ItemSharing.PERSONAL)
    vm.saveItem()
    runCurrent()

    confirmation.complete(Result.failure(refusal))
    runCurrent()

    assertEquals(RefusalReason.DELETED, vm.notices().single().reason)
    assertEquals(listOf("Milk"), vm.notices().single().itemNames)
  }

  @Test
  fun aRefusedCreationKeepsItsOwnNoticeAndReadsNothing() = runTest {
    repository.serverRead = ItemServerRead.Missing
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.addConfirmation = confirmation
    val vm = viewModel()
    vm.openAddItemDialog()
    vm.updateName("Eggs")
    vm.saveItem()
    runCurrent()

    confirmation.complete(Result.failure(refusal))
    runCurrent()

    assertEquals("Eggs", vm.uiState.value.creationSyncError?.itemNames)
    assertTrue(vm.notices().isEmpty())
    assertTrue(repository.serverReadItemIds.isEmpty())
  }

  @Test
  fun refusalsForTheSameReasonShareOneNoticeWithoutRepeatingAName() = runTest {
    repository.emitItems(listOf(milk, bread))
    repository.serverRead = ItemServerRead.Missing
    val vm = viewModel()

    refuseEdit(vm, milk)
    val first = vm.notices().single()
    refuseEdit(vm, bread)
    repository.emitItems(listOf(milk, bread)) // The refusals rolled the names back.
    runCurrent()
    refuseStatus(vm, bread, ItemStatus.EATEN)

    val shared = vm.notices().single()
    assertEquals(listOf("Renamed Milk", "Renamed Bread", "Bread"), shared.itemNames)
    assertEquals("Renamed Milk, Renamed Bread, Bread", shared.names)
    vm.dismissRefusalNotice(first)
    assertEquals(shared, vm.notices().single())
  }

  @Test
  fun refusalsForDifferentReasonsAreKeptAndDismissedIndependently() = runTest {
    repository.emitItems(listOf(milk, bread))
    repository.serverReadsById["milk"] = ItemServerRead.Missing
    repository.serverReadsById["bread"] = ItemServerRead.Found(ItemStatus.EATEN)
    val vm = viewModel()

    refuseEdit(vm, milk)
    refuseStatus(vm, bread, ItemStatus.DISCARDED)

    assertEquals(
        listOf(RefusalReason.DELETED, RefusalReason.ALREADY_EATEN), vm.notices().map { it.reason })
    vm.dismissRefusalNotice(vm.notices().first())
    assertEquals(listOf(RefusalReason.ALREADY_EATEN), vm.notices().map { it.reason })
    vm.dismissRefusalNotice(vm.notices().single())
    assertTrue(vm.notices().isEmpty())
  }
}
