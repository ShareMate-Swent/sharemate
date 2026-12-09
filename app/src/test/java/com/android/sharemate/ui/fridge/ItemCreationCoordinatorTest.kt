// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.image.FoodImage
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.model.image.PersonalPhotoReference
import com.android.sharemate.model.image.PersonalPhotoRepository
import com.android.sharemate.model.image.imageCatalogFixture
import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
import com.android.sharemate.model.item.ItemImage
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class ItemCreationCoordinatorTest {
  @get:Rule val temporary = TemporaryFolder()

  private val items = FakeItemRepository()
  private val failures = mutableListOf<String>()
  private val searched = mutableListOf<String>()
  private var searchResult: FoodImageSearchResult = FoodImageSearchResult.Found(remoteImage())
  private var searchFailure: Exception? = null
  private var uploads = 0
  private val reference =
      PersonalPhotoReference("itemPhotos/item-1/00000000-0000-0000-0000-000000000001")
  private val newItem = Item(name = "Milk", ownerId = OWNER, householdId = HOME)

  private val selector =
      FoodImageSelector(
          object : FoodImageRepository {
            override suspend fun searchByTitle(title: String): FoodImageSearchResult {
              searched += title
              searchFailure?.let { throw it }
              return searchResult
            }
          },
          imageCatalogFixture())

  private val storage =
      object : PersonalPhotoRepository {
        override suspend fun upload(itemId: String, source: File): Result<PersonalPhotoReference> {
          uploads++
          return Result.success(reference)
        }

        override suspend fun load(reference: PersonalPhotoReference) =
            Result.success(byteArrayOf(1))

        override suspend fun delete(reference: PersonalPhotoReference) = Result.success(Unit)

        override suspend fun deleteAttached(itemId: String) = Result.success(Unit)
      }
  private val files =
      object : PersonalPhotoFiles {
        override suspend fun copy(uri: String, fromCamera: Boolean) = temporary.newFile()

        override suspend fun delete(file: File) {
          file.delete()
        }
      }

  private fun TestScope.photos() = PersonalPhotoController(items, storage, files, backgroundScope)

  private fun TestScope.coordinator(
      photos: PersonalPhotoController? = null,
      scope: CoroutineScope = backgroundScope,
  ) = ItemCreationCoordinator(items, selector, photos, scope) { failures += it }

  private suspend fun PersonalPhotoController.pickPhoto(): File {
    selectAndWait("content://photo")
    return checkNotNull(draft.value.file)
  }

  private suspend fun TestScope.settle() {
    runCurrent()
    runCurrent()
  }

  private fun refusal() = Result.failure<Unit>(IOException("PERMISSION_DENIED"))

  @Test
  fun submitNeverWaitsAndTheLookupRunsOnlyOnceAfterTheConfirmation() = runTest {
    val confirmation = CompletableDeferred<Result<Unit>>()
    items.addConfirmation = confirmation
    val coordinator = coordinator()

    assertTrue(coordinator.submit(newItem) is ItemAdd.Queued)
    runCurrent()
    assertTrue(searched.isEmpty())
    assertTrue(failures.isEmpty())

    confirmation.complete(Result.success(Unit))
    settle()
    assertEquals(listOf("Milk"), searched)
    assertEquals(listOf("item-1"), items.imageUpdates.map { it.first })
  }

  @Test
  fun aRefusedCreationRunsNoLookupAndReportsTheItemName() = runTest {
    items.addConfirmation = CompletableDeferred(refusal())

    coordinator().submit(newItem)
    settle()

    assertEquals(listOf("Milk"), failures)
    assertTrue(searched.isEmpty())
    assertTrue(items.imageUpdates.isEmpty())
  }

  @Test
  fun aRejectedCreationStartsNothingAndKeepsThePhotoDraft() = runTest {
    items.addFailure = IllegalStateException("Rejected")
    val photos = photos()
    val file = photos.pickPhoto()

    val add = coordinator(photos).submit(newItem)
    settle()

    assertTrue(add is ItemAdd.Rejected)
    assertEquals(file, photos.draft.value.file)
    assertTrue(file.exists())
    assertTrue(failures.isEmpty() && searched.isEmpty())
  }

  @Test
  fun imageFailuresAreNeverAnErrorOfTheCreation() = runTest {
    val scenarios =
        listOf<() -> Unit>(
            { searchResult = FoodImageSearchResult.NotFound },
            { items.imageUpdateFailure = IOException("Offline again") },
            { items.imageUpdateFailure = CancellationException("Session closed") },
            { searchFailure = IllegalStateException("Unexpected") })
    for (arrange in scenarios) {
      searchResult = FoodImageSearchResult.Found(remoteImage())
      searchFailure = null
      items.imageUpdateFailure = null
      searched.clear()
      arrange()

      coordinator().submit(newItem)
      settle()

      assertTrue(failures.isEmpty())
      assertTrue(searched.size <= 1)
    }
  }

  @Test
  fun aConfirmedCreationWithAPhotoUploadsItInsteadOfLookingUpAnImage() = runTest {
    val confirmation = CompletableDeferred<Result<Unit>>()
    items.addConfirmation = confirmation
    val photos = photos()
    photos.pickPhoto()
    coordinator(photos).submit(newItem.copy(name = "chips salee"))
    runCurrent()
    assertEquals(0, uploads)
    assertNull(photos.draft.value.file)

    confirmation.complete(Result.success(Unit))
    settle()

    assertEquals(1, uploads)
    assertTrue(searched.isEmpty())
  }

  @Test
  fun aPhotoCopyThatWillNeverBeUploadedIsDeleted() = runTest {
    val session = Job()
    val sessionScope = CoroutineScope(StandardTestDispatcher(testScheduler) + session)
    val photos = photos()
    for (ending in listOf("refused", "cancelled", "session closed")) {
      val confirmation = CompletableDeferred<Result<Unit>>()
      items.addConfirmation = confirmation
      val file = photos.pickPhoto()
      val coordinator = coordinator(photos, sessionScope)
      val itemId = (coordinator.submit(newItem) as ItemAdd.Queued).itemId
      runCurrent()
      assertTrue(file.exists())

      when (ending) {
        "refused" -> confirmation.complete(refusal())
        "cancelled" -> coordinator.cancelFollowUp(itemId)
        else -> session.cancel()
      }
      settle()
      assertFalse(ending, file.exists())
      items.emitItems(emptyList())
    }
    assertEquals(0, uploads)
    assertTrue(searched.isEmpty())
  }

  @Test
  fun cancellingAfterTheUploadStartedOrForAnUnknownItemChangesNothing() = runTest {
    val photos = photos()
    photos.pickPhoto()
    val coordinator = coordinator(photos)
    coordinator.submit(newItem)
    settle()

    coordinator.cancelFollowUp("item-1")
    coordinator.cancelFollowUp("unknown")

    assertEquals(1, uploads)
    assertTrue(failures.isEmpty())
  }

  @Test
  fun withoutAPhotoDraftTheImageIsLookedUp() = runTest {
    coordinator(photos = null).submit(newItem)
    coordinator(photos = photos()).submit(newItem)
    settle()

    assertEquals(listOf("Milk", "Milk"), searched)
    assertEquals(0, uploads)
  }

  @Test
  fun manualChipsAndBothButtersUseCatalogTermsAndKeepTheirNames() = runTest {
    val coordinator = coordinator()
    val names = listOf("chips salee", "beurre doux", "beurre salé")
    for (name in names) {
      coordinator.submit(newItem.copy(name = name))
      settle()
    }

    assertEquals(listOf("potato chips", "butter", "butter"), searched)
    assertEquals(names, items.addedItems.map { it.name })
    assertEquals(names, items.imageUpdates.map { it.second })
  }

  @Test
  fun aPreviouslyAttachedPersonalPhotoAlsoSkipsExternalLookup() = runTest {
    val photo = ItemImage(reference = reference.path)
    coordinator().submit(newItem.copy(name = "chips salee", image = photo))
    settle()
    assertEquals(photo, items.addedItems.single().image)
    assertTrue(searched.isEmpty())
    assertTrue(items.imageUpdates.isEmpty())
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

  private companion object {
    const val OWNER = "owner"
    const val HOME = "home"
  }
}
