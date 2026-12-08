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

  /** Refuses a status write of [item] after the server read [read], and returns the notices. */
  private fun TestScope.statusRefusal(
      vm: FridgeViewModel,
      item: Item,
      status: ItemStatus,
      read: ItemServerRead
  ): List<FridgeRefusalNotice> {
    repository.serverRead = read
    repository.emitItems(listOf(item))
    runCurrent()
    refuseStatus(vm, item, status)
    return vm.notices().also { it.forEach(vm::dismissRefusalNotice) }
  }

  @Test
  fun aRefusedStatusWriteNamesItsReason() = runTest {
    val vm = viewModel()
    val failed = ItemServerRead.Failed(IOException("offline"))
    val cases =
        listOf(
            Triple(ItemServerRead.Missing, ItemStatus.EATEN, RefusalReason.DELETED),
            Triple(
                ItemServerRead.AccessDenied, ItemStatus.DISCARDED, RefusalReason.NO_LONGER_SHARED),
            // The stored status is named, whether the write was another value or the same one.
            Triple(
                ItemServerRead.Found(ItemStatus.EATEN),
                ItemStatus.DISCARDED,
                RefusalReason.ALREADY_EATEN),
            Triple(
                ItemServerRead.Found(ItemStatus.EATEN),
                ItemStatus.EATEN,
                RefusalReason.ALREADY_EATEN),
            Triple(
                ItemServerRead.Found(ItemStatus.DISCARDED),
                ItemStatus.EATEN,
                RefusalReason.ALREADY_DISCARDED),
            Triple(
                ItemServerRead.Found(ItemStatus.ACTIVE),
                ItemStatus.EATEN,
                RefusalReason.STATUS_NOT_SYNCED),
            Triple(failed, ItemStatus.EATEN, RefusalReason.STATUS_NOT_SYNCED))

    for ((read, status, reason) in cases) {
      val notices = statusRefusal(vm, milk, status, read)

      assertEquals("$read", reason, notices.single().reason)
      assertEquals(listOf("Milk"), notices.single().itemNames)
      assertNull(vm.uiState.value.statusError)
    }
    // Each refusal read once, and nothing was re-sent.
    assertEquals(cases.size, repository.serverReadItemIds.size)
    assertEquals(cases.size, repository.statusChanges.size)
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
  fun aSupersededStatusRefusalShowsNothingBeforeOrDuringTheRead() = runTest {
    for (supersedeDuringRead in listOf(false, true)) {
      val gate = CompletableDeferred<Unit>()
      repository.serverReadItemIds.clear()
      repository.serverReadGate = if (supersedeDuringRead) gate else null
      repository.emitItems(listOf(milk))
      val first = CompletableDeferred<Result<Unit>>()
      repository.statusConfirmation = first
      val vm = viewModel()
      vm.setItemStatus(milk.id, ItemStatus.EATEN)
      runCurrent()
      if (supersedeDuringRead) {
        first.complete(Result.failure(refusal))
        runCurrent()
      }
      repository.emitItems(listOf(milk)) // The refusal rolled the card back.
      runCurrent()
      repository.statusConfirmation = CompletableDeferred()
      vm.setItemStatus(milk.id, ItemStatus.DISCARDED)
      runCurrent()

      first.complete(Result.failure(refusal))
      gate.complete(Unit)
      runCurrent()

      assertTrue(vm.notices().isEmpty())
      assertEquals(if (supersedeDuringRead) 1 else 0, repository.serverReadItemIds.size)
    }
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
  fun aRefusedEditNamesItsReasonAndAFinishedItemIsNotAReason() = runTest {
    val vm = viewModel()
    val cases =
        listOf(
            ItemServerRead.Missing to RefusalReason.DELETED,
            ItemServerRead.AccessDenied to RefusalReason.NO_LONGER_SHARED,
            // The rules accept an edit of a finished item, so its status explains nothing.
            ItemServerRead.Found(ItemStatus.EATEN) to RefusalReason.EDIT_NOT_SYNCED,
            ItemServerRead.Failed(IOException("offline")) to RefusalReason.EDIT_NOT_SYNCED)

    for ((read, reason) in cases) {
      repository.serverRead = read
      repository.emitItems(listOf(milk))
      runCurrent()
      refuseEdit(vm, milk)

      assertEquals("$read", reason, vm.notices().single().reason)
      assertEquals(listOf("Renamed Milk"), vm.notices().single().itemNames)
      vm.notices().forEach(vm::dismissRefusalNotice)
    }
    assertEquals(cases.size, repository.serverReadItemIds.size)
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
  }

  @Test
  fun aRefusedCreationKeepsItsOwnNoticeAndReadsNothing() = runTest {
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
  fun refusalsAreGroupedByReasonAndDismissedIndependently() = runTest {
    repository.emitItems(listOf(milk, bread))
    repository.serverReadsById["milk"] = ItemServerRead.Missing
    repository.serverReadsById["bread"] = ItemServerRead.Found(ItemStatus.EATEN)
    val vm = viewModel()

    refuseEdit(vm, milk)
    refuseStatus(vm, bread, ItemStatus.DISCARDED)
    repository.emitItems(listOf(milk, bread)) // The refusals rolled the names back.
    runCurrent()
    refuseStatus(vm, milk, ItemStatus.EATEN)

    val deleted = vm.notices().single { it.reason == RefusalReason.DELETED }
    assertEquals(listOf("Renamed Milk", "Milk"), deleted.itemNames)
    assertEquals(
        listOf(RefusalReason.ALREADY_EATEN, RefusalReason.DELETED), vm.notices().map { it.reason })
    vm.dismissRefusalNotice(deleted)
    assertEquals(listOf(RefusalReason.ALREADY_EATEN), vm.notices().map { it.reason })
  }
}
