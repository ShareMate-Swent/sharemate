// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.barcode.BarcodeScanResult
import com.android.sharemate.model.barcode.BarcodeScanner
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.image.*
import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.ItemImage
import com.android.sharemate.model.item.ItemSharing
import com.android.sharemate.model.item.REFUSAL_READ_TIMEOUT_MS
import com.android.sharemate.model.item.RefusedWriteExplainer
import com.android.sharemate.model.product.ProductCatalogRepository
import com.android.sharemate.model.product.ProductDetails
import com.android.sharemate.model.product.ProductLookupResult
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import com.android.sharemate.ui.navigation.AddItemMethod
import com.android.sharemate.ui.photo.PhotoPickerViewModel
import com.android.sharemate.ui.photo.PhotoSource
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.*
import kotlinx.coroutines.withContext
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class FridgePersonalPhotoTest {
  @get:Rule val temporary = TemporaryFolder()
  private val items = FakeItemRepository()
  private val models = ViewModelStore()
  private val reference =
      PersonalPhotoReference("itemPhotos/item-1/00000000-0000-0000-0000-000000000001")
  private lateinit var selected: File
  private lateinit var viewModel: FridgeViewModel
  private val controller
    get() = checkNotNull(viewModel.personalPhotos)

  private var copyPhoto: suspend (String) -> File = { uri ->
    if (uri == "invalid") throw IOException("Unreadable")
    selected
  }
  private var automaticLookups = 0
  private val scanned = mutableListOf<String>()
  private var uploadedFile: File? = null
  private var uploaded = 0
  private val deleted = mutableListOf<PersonalPhotoReference>()
  private var upload: suspend () -> Result<PersonalPhotoReference> = { Result.success(reference) }
  private var deleteAttached: suspend () -> Result<Unit> = { Result.success(Unit) }
  private val storage =
      object : PersonalPhotoRepository {
        override suspend fun upload(itemId: String, source: File): Result<PersonalPhotoReference> {
          assertEquals("item-1", itemId)
          assertTrue(source.exists())
          uploadedFile = source
          uploaded++
          return upload()
        }

        override suspend fun load(reference: PersonalPhotoReference) =
            Result.success(byteArrayOf(1))

        override suspend fun delete(reference: PersonalPhotoReference): Result<Unit> {
          deleted += reference
          return Result.success(Unit)
        }

        override suspend fun deleteAttached(itemId: String) = deleteAttached()
      }

  @Before
  fun setUp() {
    Dispatchers.setMain(StandardTestDispatcher())
    selected = temporary.newFile()
    val files =
        object : PersonalPhotoFiles {
          override suspend fun copy(uri: String, fromCamera: Boolean) = copyPhoto(uri)

          override suspend fun delete(file: File) {
            file.delete()
          }
        }
    val selector =
        FoodImageSelector(
            object : FoodImageRepository {
              override suspend fun searchByTitle(title: String): FoodImageSearchResult {
                automaticLookups++
                return FoodImageSearchResult.NotFound
              }
            })
    viewModel =
        FridgeViewModel(
            items,
            RefusedWriteExplainer(items, REFUSAL_READ_TIMEOUT_MS),
            "owner",
            "home",
            selector,
            BarcodeScanner { uri ->
              scanned += uri
              BarcodeScanResult.Found("123")
            },
            object : ProductCatalogRepository {
              override suspend fun lookupByBarcode(barcode: String) =
                  ProductLookupResult.Found(ProductDetails(barcode, "Yogurt", "Farm"))
            },
            storage,
            files,
            expirationPreferences =
                ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
            fridgeType = FridgeType.SHARED,
            currentUserDisplayName = "Owner",
            memberNameRepository = testMemberNameRepository(),
            pseudoRepository = testPseudoRepository(),
        )
    models.put("fridge", viewModel)
  }

  @After
  fun tearDown() {
    models.clear()
    Dispatchers.resetMain()
  }

  private fun TestScope.selectPhoto() {
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    controller.select("content://gallery/selected")
    runCurrent()
  }

  @Test
  fun cancellingCameraImportReleasesLateCopyAndKeepsPreviousPhotoUsable() = runTest {
    selectPhoto()
    val replacement = temporary.newFile()
    val copying = CompletableDeferred<Unit>()
    copyPhoto = {
      withContext(NonCancellable) {
        copying.await()
        replacement
      }
    }
    val importing = launch {
      controller.selectAndWait("file:///camera/replacement", fromCamera = true)
    }
    runCurrent()
    assertTrue(controller.draft.value.importing)

    importing.cancel()
    copying.complete(Unit)
    importing.join()

    assertEquals(PersonalPhotoDraft(selected), controller.draft.value)
    assertTrue(selected.exists())
    assertFalse(replacement.exists())
    viewModel.saveItem()
    runCurrent()
    assertEquals(reference.path, viewModel.uiState.value.items.single().image?.reference)
    assertEquals(1, uploaded)
  }

  @Test
  fun cameraConfirmationCannotStartASecondCopyWhileImporting() = runTest {
    selectPhoto()
    val replacement = temporary.newFile()
    val copying = CompletableDeferred<File>()
    val requests = mutableListOf<String>()
    copyPhoto = {
      requests += it
      copying.await()
    }
    val importing = launch { controller.selectAndWait("file:///camera/first", fromCamera = true) }
    runCurrent()

    val failure =
        runCatching { controller.selectAndWait("file:///camera/second", fromCamera = true) }
            .exceptionOrNull()
    assertTrue(failure is IllegalStateException)
    assertEquals(listOf("file:///camera/first"), requests)
    assertEquals(selected, controller.draft.value.file)

    copying.complete(replacement)
    importing.join()
    assertEquals(PersonalPhotoDraft(replacement), controller.draft.value)
    assertFalse(selected.exists())
  }

  @Test
  fun cameraConfirmationWaitsForCopyBeforeSourceCleanupAndItemSave() = runTest {
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    viewModel.updateName("Milk")
    val source = temporary.newFile()
    val uri = "file://${source.path}"
    val copy = CompletableDeferred<File>()
    copyPhoto = {
      assertEquals(uri, it)
      copy.await()
    }
    val camera =
        PhotoPickerViewModel(
            object : TemporaryPhotoStore {
              override suspend fun createCapture() = uri

              override suspend fun importImage(uri: String): String = error("Unexpected gallery")

              override suspend fun validate(uri: String) {
                assertTrue(source.exists())
              }

              override suspend fun delete(uri: String) {
                source.delete()
              }
            },
            SavedStateHandle())
    models.put("camera", camera)
    camera.open()
    camera.capture { assertEquals(uri, it) }
    runCurrent()
    camera.confirm { controller.selectAndWait(it.uri, it.source == PhotoSource.CAMERA) }
    runCurrent()
    viewModel.saveItem()
    assertTrue(controller.draft.value.importing)
    assertTrue(items.addedItems.isEmpty())
    assertTrue(source.exists())
    copy.complete(selected)
    runCurrent()
    assertTrue(camera.state.value.confirmed)
    camera.reset()
    runCurrent()
    assertFalse(source.exists())
    assertTrue(selected.exists())
    viewModel.saveItem()
    runCurrent()
    assertEquals(reference.path, viewModel.uiState.value.items.single().image?.reference)
    assertEquals(1, uploaded)
    assertEquals(0, automaticLookups)
  }

  @Test
  fun scanningAfterChoosingAPhotoSavesTheCatalogNameAndOriginalPhoto() = runTest {
    selectPhoto()
    assertTrue(scanned.isEmpty())
    assertEquals(selected, controller.draft.value.file)

    val barcodeUri = "file:///private/barcode.jpg"
    viewModel.confirmBarcodeImage(barcodeUri)
    assertEquals(listOf(barcodeUri), scanned)
    assertEquals("Yogurt — Farm", viewModel.uiState.value.itemName)
    assertEquals(selected, controller.draft.value.file)
    viewModel.saveItem()
    runCurrent()

    val saved = viewModel.uiState.value.items.single()
    assertEquals("Yogurt — Farm", saved.name)
    assertEquals(selected, uploadedFile)
    assertEquals(reference.path, saved.image?.reference)
    assertEquals(1, uploaded)
    assertEquals(0, automaticLookups)
  }

  @Test
  fun savesBeforeUploadAndShowsTheAttachedReferenceFromInventory() = runTest {
    val save = CompletableDeferred<Result<Unit>>()
    val transfer = CompletableDeferred<Unit>()
    items.addConfirmation = save
    upload = {
      transfer.await()
      Result.success(reference)
    }
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    assertEquals(0, uploaded)
    assertFalse(viewModel.uiState.value.isAddItemDialogOpen)
    save.complete(Result.success(Unit))
    runCurrent()
    assertEquals(1, uploaded)
    val saved = viewModel.uiState.value.items.single()
    assertNull(saved.image)
    transfer.complete(Unit)
    runCurrent()
    assertEquals(
        saved.copy(image = ItemImage(reference = reference.path)),
        viewModel.uiState.value.items.single())
    assertEquals(1, items.addedItems.size)
    assertEquals(0, automaticLookups)
    assertFalse(selected.exists())
  }

  @Test
  fun deletingAnItemWhoseAddIsPendingNeverUploadsItsPhoto() = runTest {
    val save = CompletableDeferred<Result<Unit>>()
    items.addConfirmation = save
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    viewModel.requestRemoval(viewModel.uiState.value.items.single().id)
    viewModel.confirmRemoval()
    runCurrent()

    save.complete(Result.success(Unit))
    runCurrent()

    assertEquals(listOf("item-1"), items.queuedDeletionIds)
    assertEquals(0, uploaded)
    assertEquals(0, automaticLookups)
    assertFalse(selected.exists())
  }

  @Test
  fun personalPhotoAndOwnershipSurviveAtomicSharingAndOrdinaryEdits() = runTest {
    selectPhoto()
    viewModel.updateSharing(ItemSharing.PERSONAL)
    viewModel.saveItem()
    runCurrent()
    val personal = viewModel.uiState.value.items.single()
    assertEquals(ItemSharing.PERSONAL, personal.sharing)
    assertEquals("owner", personal.ownerId)
    assertEquals("home", personal.householdId)
    assertEquals(reference.path, personal.image?.reference)
    assertEquals(
        ItemOwnership(ItemSharing.PERSONAL, "Owner", true),
        viewModel.uiState.value.ownershipFor(personal))
    viewModel.openEditItemDialog(personal.id)
    viewModel.updateName("Oat milk")
    viewModel.updateSharing(ItemSharing.SHARED)
    viewModel.saveItem()
    runCurrent()
    val shared = viewModel.uiState.value.items.single()
    assertEquals(personal.copy(name = "Oat milk", sharing = ItemSharing.SHARED), shared)
    assertEquals(1, uploaded)
    assertEquals(0, automaticLookups)
  }

  @Test
  fun cancellingSelectionDiscardsPhotoAndRestoresPersonalDraft() = runTest {
    selectPhoto()
    viewModel.updateSharing(ItemSharing.PERSONAL)
    viewModel.dismissAddItemDialog()
    runCurrent()
    assertFalse(selected.exists())
    assertNull(controller.draft.value.file)
    assertTrue(items.addedItems.isEmpty())
    assertEquals(0, uploaded)
    viewModel.openAddItemDialog(AddItemMethod.MANUAL)
    assertEquals(ItemSharing.PERSONAL, viewModel.uiState.value.itemSharing)
  }

  @Test
  fun invalidReplacementAndFailedCreationPreserveTheDraft() = runTest {
    selectPhoto()
    controller.select(null)
    controller.select("invalid")
    runCurrent()
    assertTrue(controller.draft.value.rejected)
    assertEquals(selected, controller.draft.value.file)
    items.returnNullOnAdd = true
    viewModel.saveItem()
    runCurrent()
    assertEquals(FridgeFormError.SAVE_FAILED, viewModel.uiState.value.formError)
    assertEquals(selected, controller.draft.value.file)
    assertEquals(0, uploaded)
    viewModel.dismissAddItemDialog()
    runCurrent()
    assertFalse(selected.exists())
  }

  @Test
  fun failedUploadLeavesTheItemAndClearsTheMessageAfterTenSeconds() = runTest {
    upload = { Result.failure(IOException("Offline")) }
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    assertEquals("Milk", controller.failure.value)
    assertNull(viewModel.uiState.value.items.single().image)
    assertFalse(selected.exists())
    advanceTimeBy(9_999)
    runCurrent()
    assertEquals("Milk", controller.failure.value)
    advanceTimeBy(1)
    runCurrent()
    assertNull(controller.failure.value)
    assertEquals(1, items.addedItems.size)
  }

  @Test
  fun staleUploadDoesNotOverwriteAnImageAndDeletesItsUnusedBlob() = runTest {
    val transfer = CompletableDeferred<Unit>()
    upload = {
      transfer.await()
      Result.success(reference)
    }
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    val updated =
        viewModel.uiState.value.items.single().copy(image = ItemImage(reference = "other"))
    items.emitItems(listOf(updated))
    transfer.complete(Unit)
    runCurrent()
    assertEquals(updated, viewModel.uiState.value.items.single())
    assertEquals(listOf(reference), deleted)
  }

  @Test
  fun itemRenamedDuringUploadStillReceivesTheChosenPhoto() = runTest {
    val transfer = CompletableDeferred<Unit>()
    upload = {
      transfer.await()
      Result.success(reference)
    }
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    val renamed = viewModel.uiState.value.items.single().copy(name = "Oat milk")
    items.emitItems(listOf(renamed))
    transfer.complete(Unit)
    runCurrent()
    assertEquals(
        renamed.copy(image = ItemImage(reference = reference.path)),
        viewModel.uiState.value.items.single())
    assertEquals(
        listOf(Triple(renamed.id, null, ItemImage(reference = reference.path))), items.imageUpdates)
    assertTrue(deleted.isEmpty())
    assertNull(controller.failure.value)
    assertFalse(selected.exists())
  }

  @Test
  fun itemDeletedDuringUploadIsNotRecreatedAndItsBlobIsDeleted() = runTest {
    val transfer = CompletableDeferred<Unit>()
    upload = {
      transfer.await()
      Result.success(reference)
    }
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    items.emitItems(emptyList())
    transfer.complete(Unit)
    runCurrent()
    assertTrue(viewModel.uiState.value.items.isEmpty())
    assertEquals(listOf(reference), deleted)
    assertEquals("Milk", controller.failure.value)
    assertFalse(selected.exists())
  }

  @Test
  fun uncertainAttachmentDoesNotDeleteAPotentiallyReferencedBlob() = runTest {
    items.imageUpdateFailure = IOException("Confirmation lost")
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    assertEquals("Milk", controller.failure.value)
    assertTrue(deleted.isEmpty())
    assertFalse(selected.exists())
  }

  @Test
  fun sessionEndCancelsUploadAndReleasesThePrivateCopy() = runTest {
    upload = { CompletableDeferred<Result<PersonalPhotoReference>>().await() }
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    assertTrue(selected.exists())
    models.clear()
    runCurrent()
    assertFalse(selected.exists())
    assertTrue(items.imageUpdates.isEmpty())
  }

  @Test
  fun removingAnItemWaitsForItsPhotoAndKeepsTheItemOnStorageFailure() = runTest {
    selectPhoto()
    viewModel.saveItem()
    runCurrent()
    val removal = CompletableDeferred<Result<Unit>>()
    deleteAttached = { removal.await() }
    viewModel.requestRemoval("item-1")
    viewModel.confirmRemoval()
    runCurrent()
    assertTrue(items.deletedItemIds.isEmpty())
    removal.complete(Result.failure(IOException("Offline")))
    runCurrent()
    assertTrue(viewModel.uiState.value.removalFailed)
    assertTrue(items.deletedItemIds.isEmpty())
    deleteAttached = { Result.success(Unit) }
    viewModel.confirmRemoval()
    runCurrent()
    assertEquals(listOf("item-1"), items.deletedItemIds)
  }

  @Test
  fun replacementBlocksSaveAndExtraSelectionsUntilTheCopyIsReady() = runTest {
    selectPhoto()
    val replacement = temporary.newFile()
    val pendingCopy = CompletableDeferred<File>()
    val requests = mutableListOf<String>()
    copyPhoto = { uri ->
      requests += uri
      pendingCopy.await()
    }

    controller.select("content://gallery/replacement")
    runCurrent()
    controller.select("content://gallery/extra")
    viewModel.saveItem()
    runCurrent()

    assertEquals(listOf("content://gallery/replacement"), requests)
    assertEquals(selected, controller.draft.value.file)
    assertTrue(selected.exists())
    assertTrue(items.addedItems.isEmpty())

    pendingCopy.complete(replacement)
    runCurrent()
    assertEquals(replacement, controller.draft.value.file)
    assertFalse(selected.exists())
    viewModel.saveItem()
    runCurrent()
    assertEquals(reference.path, viewModel.uiState.value.items.single().image?.reference)
    assertFalse(replacement.exists())
  }

  @Test
  fun dismissingDuringReplacementCancelsTheImportAndReleasesThePreviousDraft() = runTest {
    selectPhoto()
    val cancelled = CompletableDeferred<Unit>()
    copyPhoto = {
      try {
        awaitCancellation()
      } finally {
        cancelled.complete(Unit)
      }
    }
    controller.select("content://gallery/replacement")
    runCurrent()

    viewModel.dismissAddItemDialog()
    runCurrent()

    assertTrue(cancelled.isCompleted)
    assertEquals(PersonalPhotoDraft(), controller.draft.value)
    assertFalse(selected.exists())
    assertEquals(0, uploaded)
  }

  @Test
  fun removalWaitsForInFlightUploadAndTimesOutIfStorageNeverConfirmsDeletion() = runTest {
    val transfer = CompletableDeferred<Unit>()
    upload = {
      transfer.await()
      Result.success(reference)
    }
    var storageDeletionStarted = false
    deleteAttached = {
      storageDeletionStarted = true
      awaitCancellation()
    }
    selectPhoto()
    viewModel.saveItem()
    runCurrent()

    viewModel.requestRemoval("item-1")
    viewModel.confirmRemoval()
    runCurrent()
    assertFalse(storageDeletionStarted)
    assertTrue(items.queuedDeletionIds.isEmpty())

    transfer.complete(Unit)
    runCurrent()
    assertTrue(storageDeletionStarted)
    assertEquals(reference.path, viewModel.uiState.value.items.single().image?.reference)
    assertTrue(items.queuedDeletionIds.isEmpty())

    advanceTimeBy(20_000)
    runCurrent()
    assertTrue(viewModel.uiState.value.removalFailed)
    assertTrue(items.queuedDeletionIds.isEmpty())
    assertEquals("item-1", viewModel.uiState.value.items.single().id)
  }
}
