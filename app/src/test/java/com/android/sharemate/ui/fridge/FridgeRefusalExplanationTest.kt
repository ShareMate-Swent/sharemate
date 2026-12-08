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
import com.android.sharemate.ui.navigation.AddItemMethod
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
  fun aRefusedStatusWriteIsExplainedByOneReadAndNothingIsResent() = runTest {
    repository.emitItems(listOf(milk))
    repository.serverRead = ItemServerRead.Found(ItemStatus.EATEN)
    val vm = viewModel()

    refuseStatus(vm, milk, ItemStatus.DISCARDED)

    assertEquals(RefusalReason.ALREADY_EATEN, vm.notices().single().reason)
    assertEquals(listOf("Milk"), vm.notices().single().itemNames)
    assertNull(vm.uiState.value.statusError)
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
  fun aRefusedEditOrSharingChangeIsExplainedAndAFinishedItemIsNotAReason() = runTest {
    repository.emitItems(listOf(milk))
    val vm = viewModel()
    // A finished item explains nothing for an edit: the rules accept such edits.
    repository.serverRead = ItemServerRead.Found(ItemStatus.EATEN)
    refuseEdit(vm, milk)
    assertEquals(RefusalReason.EDIT_NOT_SYNCED, vm.notices().single().reason)
    vm.notices().forEach(vm::dismissRefusalNotice)

    repository.serverRead = ItemServerRead.Missing
    repository.emitItems(listOf(milk))
    runCurrent()
    val confirmation = CompletableDeferred<Result<Unit>>()
    repository.editConfirmation = confirmation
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
    vm.openAddItemDialog(AddItemMethod.MANUAL)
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

    assertEquals(
        listOf(RefusalReason.DELETED, RefusalReason.ALREADY_EATEN), vm.notices().map { it.reason })
    vm.dismissRefusalNotice(vm.notices().first())
    assertEquals(listOf(RefusalReason.ALREADY_EATEN), vm.notices().map { it.reason })
  }
}
