// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.profile

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Checks copying, uploading, retrying and cleaning up a new profile photo. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfilePhotoUploaderTest {
  private val dispatcher = StandardTestDispatcher()
  /** Runs on the scheduler of `runTest`, so `advanceUntilIdle` runs its work. */
  private val scope = CoroutineScope(SupervisorJob() + dispatcher)
  private val events = mutableListOf<String>()
  private val reported = mutableListOf<PhotoUploadState>()
  private val photos = FakeProfilePhotoRepository(events)
  private val files = FakePersonalPhotoFiles(events)
  private var uploads = 0

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    scope.cancel()
    Dispatchers.resetMain()
  }

  /** An uploader on the test scope, set to [userId] unless it is null. */
  private fun createUploader(userId: String? = USER): ProfilePhotoUploader =
      ProfilePhotoUploader(
              photos, files, scope, dispatcher, TIMEOUT_MS, onUploaded = { uploads++ }) {
                reported += it
              }
          .also { uploader -> userId?.let(uploader::switchUser) }

  @Test
  fun aChangedPhotoIsUploadedForTheUserThenTheSessionIsRefreshedAndTheCopyDeleted() = runTest {
    val uploader = createUploader()

    uploader.change("content://a", fromCamera = true)
    assertTrue(uploader.state.isUploading)
    advanceUntilIdle()

    assertEquals(listOf("content://a" to true), files.copies)
    assertEquals(listOf(USER to File("copy-a")), photos.uploads)
    assertEquals(1, uploads)
    assertEquals(listOf(File("copy-a")), files.deleted)
    assertEquals(PhotoUploadState(), uploader.state)
    assertEquals(uploader.state, reported.last())
  }

  @Test
  fun anInvalidPhotoShowsItsErrorWithoutUploading() = runTest {
    val uploader = createUploader()
    files.failure = IllegalArgumentException("too large")

    uploader.change("content://a", fromCamera = false)

    assertEquals(ProfilePhotoError.INVALID_PHOTO, uploader.state.error)
    assertTrue(photos.uploads.isEmpty())
    assertFalse(uploader.state.isUploading)
  }

  @Test
  fun aFailedUploadKeepsTheCopyForRetryAndANewPhotoReplacesIt() = runTest {
    val uploader = createUploader()
    photos.next = { Result.failure(IllegalStateException("offline")) }

    uploader.change("content://a", fromCamera = false)
    advanceUntilIdle()
    assertEquals(ProfilePhotoError.UPLOAD_FAILED, uploader.state.error)
    uploader.retry()
    advanceUntilIdle()
    assertEquals(2, photos.uploads.size)
    assertEquals(File("copy-a"), photos.uploads.last().second)
    assertTrue(files.deleted.isEmpty())
    assertEquals(0, uploads)

    photos.next = { Result.success("url") }
    uploader.change("content://b", fromCamera = false)
    advanceUntilIdle()
    assertEquals(listOf(File("copy-a"), File("copy-b")), files.deleted)
    assertEquals(File("copy-b"), photos.uploads.last().second)
    assertNull(uploader.state.error)
    assertEquals(1, uploads)
  }

  @Test
  fun anUploadThatThrowsIsReportedAsAFailedUpload() = runTest {
    val uploader = createUploader()
    photos.next = { throw IllegalStateException("boom") }

    uploader.change("content://a", fromCamera = false)
    advanceUntilIdle()

    assertEquals(ProfilePhotoError.UPLOAD_FAILED, uploader.state.error)
    assertFalse(uploader.state.isUploading)
    assertEquals(0, uploads)
  }

  @Test
  fun photoChangesAreIgnoredWhileUploadingAndClosingCancelsBeforeDeleting() = runTest {
    val uploader = createUploader()
    photos.next = { CompletableDeferred<Result<String>>().await() }
    uploader.change("content://a", fromCamera = false)
    runCurrent()

    uploader.change("content://b", fromCamera = false)
    uploader.retry()
    runCurrent()
    assertEquals(1, files.copies.size)
    assertEquals(1, photos.uploads.size)

    uploader.close()
    runCurrent()
    assertEquals(listOf("upload cancelled", "delete copy-a"), events)
    assertNull(uploader.state.error)
    assertFalse(uploader.state.isUploading)
  }

  @Test
  fun aSecondPhotoCopiedWhileTheFirstUploadsIsDeletedWithoutUploading() = runTest {
    val uploader = createUploader()
    val gate = CompletableDeferred<Unit>()
    files.copyGate = gate
    photos.next = { CompletableDeferred<Result<String>>().await() }

    val first = launch { uploader.change("content://a", fromCamera = false) }
    val second = launch { uploader.change("content://b", fromCamera = false) }
    runCurrent()
    gate.complete(Unit)
    runCurrent()

    assertEquals(listOf(USER to File("copy-a")), photos.uploads)
    assertEquals(listOf(File("copy-b")), files.deleted)
    first.cancel()
    second.cancel()
  }

  @Test
  fun aPhotoCopiedAfterTheUploaderWasClosedIsDeletedAndNeverUploaded() = runTest {
    val uploader = createUploader()
    val gate = CompletableDeferred<Unit>()
    files.copyGate = gate
    launch { uploader.change("content://a", fromCamera = false) }
    advanceUntilIdle()

    uploader.close()
    gate.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf(File("copy-a")), files.deleted)
    assertTrue(photos.uploads.isEmpty())
  }

  @Test
  fun closingWithoutAPendingPhotoDeletesNothing() = runTest {
    val uploader = createUploader()

    uploader.close()
    advanceUntilIdle()

    assertTrue(files.deleted.isEmpty())
    assertTrue(events.isEmpty())
  }

  @Test
  fun retryingWithoutAFailedPhotoDoesNothing() = runTest {
    val uploader = createUploader()

    uploader.retry()
    advanceUntilIdle()

    assertTrue(photos.uploads.isEmpty())
    assertFalse(uploader.state.isUploading)
  }

  @Test
  fun aPhotoPickedWithoutAUserIsCopiedButNotUploaded() = runTest {
    val uploader = createUploader(userId = null)

    uploader.change("content://a", fromCamera = false)
    advanceUntilIdle()
    uploader.retry()
    advanceUntilIdle()

    assertEquals(1, files.copies.size)
    assertTrue(photos.uploads.isEmpty())
    assertFalse(uploader.state.isUploading)
    assertNull(uploader.state.error)
  }

  @Test
  fun aFailedPhotoOfOneUserIsNotRetriedAsTheNextUser() = runTest {
    val uploader = createUploader()
    photos.next = { Result.failure(IllegalStateException("offline")) }
    uploader.change("content://a", fromCamera = false)
    advanceUntilIdle()
    assertEquals(ProfilePhotoError.UPLOAD_FAILED, uploader.state.error)

    uploader.switchUser(OTHER_USER)
    uploader.retry()
    advanceUntilIdle()

    assertEquals(listOf(USER to File("copy-a")), photos.uploads)
    assertEquals(listOf(File("copy-a")), files.deleted)
    assertEquals(PhotoUploadState(), uploader.state)
    assertEquals(0, uploads)
  }

  @Test
  fun anUploadRunningAtAnAccountSwitchIsCancelledAndNeverRefreshesTheNewUser() = runTest {
    val uploader = createUploader()
    photos.next = { CompletableDeferred<Result<String>>().await() }
    uploader.change("content://a", fromCamera = false)
    runCurrent()
    assertTrue(uploader.state.isUploading)

    uploader.switchUser(OTHER_USER)
    runCurrent()

    assertEquals(listOf("upload cancelled", "delete copy-a"), events)
    assertEquals(PhotoUploadState(), uploader.state)
    assertEquals(0, uploads)
  }

  @Test
  fun theCancelledUploadOfAPreviousUserDoesNotEndTheUploadOfTheNewUser() = runTest {
    val uploader = createUploader()
    photos.next = { CompletableDeferred<Result<String>>().await() }
    uploader.change("content://a", fromCamera = false)
    runCurrent()

    uploader.switchUser(OTHER_USER)
    val newUserUpload = CompletableDeferred<Result<String>>()
    photos.next = { newUserUpload.await() }
    uploader.change("content://b", fromCamera = false)
    runCurrent()

    assertTrue(uploader.state.isUploading)
    assertEquals(OTHER_USER to File("copy-b"), photos.uploads.last())

    newUserUpload.complete(Result.success("url"))
    runCurrent()

    assertFalse(uploader.state.isUploading)
    assertEquals(1, uploads)
    assertEquals(listOf(File("copy-a"), File("copy-b")), files.deleted)
  }

  @Test
  fun aPhotoCopiedAfterAnAccountSwitchIsDeletedAndNeverUploaded() = runTest {
    val uploader = createUploader()
    val gate = CompletableDeferred<Unit>()
    files.copyGate = gate
    launch { uploader.change("content://a", fromCamera = false) }
    advanceUntilIdle()

    uploader.switchUser(OTHER_USER)
    gate.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf(File("copy-a")), files.deleted)
    assertTrue(photos.uploads.isEmpty())
    assertEquals(PhotoUploadState(), uploader.state)
  }

  @Test
  fun switchingToTheSameUserKeepsAFailedPhotoForRetry() = runTest {
    val uploader = createUploader()
    photos.next = { Result.failure(IllegalStateException("offline")) }
    uploader.change("content://a", fromCamera = false)
    advanceUntilIdle()

    uploader.switchUser(USER)
    photos.next = { Result.success("url") }
    uploader.retry()
    advanceUntilIdle()

    assertEquals(2, photos.uploads.size)
    assertEquals(1, uploads)
    assertNull(uploader.state.error)
  }

  @Test
  fun aPhotoPickedBeforeAnyUserIsKeptForTheFirstUser() = runTest {
    val uploader = createUploader(userId = null)
    uploader.change("content://a", fromCamera = false)

    uploader.switchUser(USER)
    uploader.retry()
    advanceUntilIdle()

    assertEquals(listOf(USER to File("copy-a")), photos.uploads)
    assertEquals(1, uploads)
  }

  @Test
  fun anUploadThatNeverEndsFailsAtTheTimeoutKeepsTheCopyAndCanBeRetried() = runTest {
    val uploader = createUploader()
    photos.next = { CompletableDeferred<Result<String>>().await() }
    uploader.change("content://a", fromCamera = false)

    advanceTimeBy(TIMEOUT_MS - 1)
    runCurrent()
    assertTrue(uploader.state.isUploading)
    assertNull(uploader.state.error)

    advanceTimeBy(1)
    runCurrent()
    assertEquals(ProfilePhotoError.UPLOAD_FAILED, uploader.state.error)
    assertFalse(uploader.state.isUploading)
    assertEquals(listOf("upload cancelled"), events)
    assertTrue(files.deleted.isEmpty())
    assertEquals(0, uploads)

    photos.next = { Result.success("url") }
    uploader.retry()
    advanceUntilIdle()
    assertEquals(listOf(USER to File("copy-a"), USER to File("copy-a")), photos.uploads)
    assertEquals(listOf(File("copy-a")), files.deleted)
    assertNull(uploader.state.error)
    assertEquals(1, uploads)
  }

  @Test
  fun anUploadThatEndsJustBeforeTheTimeoutSucceeds() = runTest {
    val uploader = createUploader()
    val finish = CompletableDeferred<Result<String>>()
    photos.next = { finish.await() }
    uploader.change("content://a", fromCamera = false)

    advanceTimeBy(TIMEOUT_MS - 1)
    runCurrent()
    finish.complete(Result.success("url"))
    runCurrent()

    assertNull(uploader.state.error)
    assertFalse(uploader.state.isUploading)
    assertEquals(1, uploads)
    assertEquals(listOf(File("copy-a")), files.deleted)
  }

  private companion object {
    const val USER = "user-1"
    const val OTHER_USER = "user-2"
    const val TIMEOUT_MS = 30_000L
  }
}
