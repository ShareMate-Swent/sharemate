// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.fridge

import com.android.sharemate.model.image.FoodImage
import com.android.sharemate.model.image.FoodImageRepository
import com.android.sharemate.model.image.FoodImageSearchResult
import com.android.sharemate.model.image.FoodImageSelector
import com.android.sharemate.model.image.PersonalPhotoFiles
import com.android.sharemate.model.image.PersonalPhotoReference
import com.android.sharemate.model.image.PersonalPhotoRepository
import com.android.sharemate.model.item.FakeItemRepository
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemAdd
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
import org.junit.Assert.assertNotNull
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
          })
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

  @Test
  fun submitReturnsAtOnceWhileTheServerNeverAnswers() = runTest {
    items.addConfirmation = CompletableDeferred()
    val coordinator = coordinator()

    val add = coordinator.submit(newItem)
    runCurrent()

    assertTrue(add is ItemAdd.Queued)
    assertTrue(searched.isEmpty())
    assertTrue(items.imageUpdates.isEmpty())
    assertTrue(failures.isEmpty())
  }

  @Test
  fun theImageLookupRunsOnlyAfterTheConfirmationAndOnlyOnce() = runTest {
    val confirmation = CompletableDeferred<Result<Unit>>()
    items.addConfirmation = confirmation
    val coordinator = coordinator()
    coordinator.submit(newItem)
    runCurrent()
    assertTrue(searched.isEmpty())

    confirmation.complete(Result.success(Unit))
    runCurrent()
    runCurrent()

    assertEquals(listOf("Milk"), searched)
    assertEquals(listOf("item-1"), items.imageUpdates.map { it.first })
    assertTrue(failures.isEmpty())
  }

  @Test
  fun aRefusedCreationRunsNoLookupAndReportsTheItemName() = runTest {
    val confirmation = CompletableDeferred<Result<Unit>>()
    items.addConfirmation = confirmation
    val coordinator = coordinator()
    coordinator.submit(newItem)
    runCurrent()

    confirmation.complete(Result.failure(IOException("PERMISSION_DENIED")))
    runCurrent()

    assertEquals(listOf("Milk"), failures)
    assertTrue(searched.isEmpty())
    assertTrue(items.imageUpdates.isEmpty())
  }

  @Test
  fun aRejectedCreationStartsNothingAndKeepsThePhotoDraft() = runTest {
    items.addFailure = IllegalStateException("Rejected")
    val photos = photos()
    val file = photos.pickPhoto()
    val coordinator = coordinator(photos)

    val add = coordinator.submit(newItem)
    runCurrent()

    assertTrue(add is ItemAdd.Rejected)
    assertEquals(file, photos.draft.value.file)
    assertTrue(file.exists())
    assertTrue(failures.isEmpty())
    assertTrue(searched.isEmpty())
  }

  @Test
  fun anItemWithoutAnAutomaticImageIsLeftAlone() = runTest {
    searchResult = FoodImageSearchResult.NotFound
    coordinator().submit(newItem)

    runCurrent()
    runCurrent()

    assertEquals(listOf("Milk"), searched)
    assertTrue(items.imageUpdates.isEmpty())
    assertTrue(failures.isEmpty())
  }

  @Test
  fun aFailedImageUpdateIsNotAnErrorOfTheCreationAndIsNotRetried() = runTest {
    items.imageUpdateFailure = IOException("Offline again")
    coordinator().submit(newItem)

    runCurrent()
    runCurrent()

    assertEquals(1, items.imageUpdates.size)
    assertEquals(1, searched.size)
    assertTrue(failures.isEmpty())
  }

  @Test
  fun aFailingImageSearchIsNotAnErrorOfTheCreation() = runTest {
    searchFailure = IOException("No network")
    coordinator().submit(newItem)

    runCurrent()
    runCurrent()

    assertTrue(items.imageUpdates.isEmpty())
    assertTrue(failures.isEmpty())
  }

  @Test
  fun aCancelledImageUpdateStopsTheFollowUpWithoutAnError() = runTest {
    items.imageUpdateFailure = CancellationException("Session closed")
    coordinator().submit(newItem)

    runCurrent()
    runCurrent()

    assertEquals(1, items.imageUpdates.size)
    assertTrue(failures.isEmpty())
  }

  @Test
  fun aConfirmedCreationWithAPhotoUploadsItInsteadOfLookingUpAnImage() = runTest {
    val confirmation = CompletableDeferred<Result<Unit>>()
    items.addConfirmation = confirmation
    val photos = photos()
    photos.pickPhoto()
    val coordinator = coordinator(photos)
    coordinator.submit(newItem)
    runCurrent()
    assertEquals(0, uploads)
    assertNull(photos.draft.value.file)

    confirmation.complete(Result.success(Unit))
    runCurrent()
    runCurrent()

    assertEquals(1, uploads)
    assertTrue(searched.isEmpty())
  }

  @Test
  fun aRefusedCreationDeletesThePhotoCopyAndUploadsNothing() = runTest {
    val confirmation = CompletableDeferred<Result<Unit>>()
    items.addConfirmation = confirmation
    val photos = photos()
    val file = photos.pickPhoto()
    coordinator(photos).submit(newItem)
    runCurrent()
    assertTrue(file.exists())

    confirmation.complete(Result.failure(IOException("PERMISSION_DENIED")))
    runCurrent()

    assertFalse(file.exists())
    assertEquals(0, uploads)
    assertEquals(listOf("Milk"), failures)
  }

  @Test
  fun closingTheSessionBeforeTheAnswerDeletesThePhotoCopy() = runTest {
    items.addConfirmation = CompletableDeferred()
    val photos = photos()
    val file = photos.pickPhoto()
    val session = Job()
    coordinator(photos, CoroutineScope(StandardTestDispatcher(testScheduler) + session))
        .submit(newItem)
    runCurrent()
    assertTrue(file.exists())

    session.cancel()
    runCurrent()

    assertFalse(file.exists())
    assertEquals(0, uploads)
    assertTrue(failures.isEmpty())
  }

  @Test
  fun aCoordinatorWithoutPhotosStillCreatesAndLooksUpTheImage() = runTest {
    val add = coordinator(photos = null).submit(newItem)
    runCurrent()
    runCurrent()

    assertNotNull(add as? ItemAdd.Queued)
    assertEquals(listOf("Milk"), searched)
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
