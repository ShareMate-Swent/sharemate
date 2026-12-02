// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.settings

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.auth.AuthError
import com.android.sharemate.model.auth.AuthException
import com.android.sharemate.model.auth.AuthSession
import com.android.sharemate.model.auth.SignInProvider
import com.android.sharemate.model.image.UPLOAD_TIMEOUT_MS
import com.android.sharemate.ui.profile.FakeAuthRepository
import com.android.sharemate.ui.profile.FakePersonalPhotoFiles
import com.android.sharemate.ui.profile.FakeProfilePhotoRepository
import com.android.sharemate.ui.profile.ProfilePhotoError
import com.android.sharemate.ui.profile.PseudoEditError
import com.android.sharemate.ui.profile.RecordingPseudoRepository
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/**
 * Checks what only [EditProfileViewModel] does: following the session, combining the pseudo and
 * photo states, and wiring [EditProfileViewModel.updatePseudo] and the other actions to the shared
 * classes. Their own behaviour is tested in `ProfilePseudoEditorTest` and
 * `ProfilePhotoUploaderTest`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EditProfileViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private val session =
      AuthSession(
          uid = "user-1",
          email = "user@example.com",
          displayName = "Inge",
          photoUrl = "https://example.org/photo.png",
          provider = SignInProvider.GOOGLE)
  private lateinit var auth: FakeAuthRepository
  private lateinit var pseudos: RecordingPseudoRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    auth = FakeAuthRepository(session)
    pseudos = RecordingPseudoRepository("Inge")
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private val events = mutableListOf<String>()
  private val photos = FakeProfilePhotoRepository(events)
  private val files = FakePersonalPhotoFiles(events)

  private fun createViewModel() = EditProfileViewModel(auth, pseudos, photos, files)

  @Test
  fun showsThePhotoOfTheSessionAndTheSavedPseudoOnceLoaded() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    assertEquals(
        EditProfileUiState(
            photoUrl = "https://example.org/photo.png", pseudo = "Inge", savedPseudo = "Inge"),
        viewModel.state.value)
  }

  @Test
  fun followsThePhotoOfTheSession() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    auth.sessionState.value = session.copy(photoUrl = "https://example.org/new.png")
    advanceUntilIdle()

    assertEquals("https://example.org/new.png", viewModel.state.value.photoUrl)
  }

  @Test
  fun readsTheNewUsersPseudoAfterTheSessionChangesAndIgnoresTheFirstUsersLoad() = runTest {
    val firstUserLoad = CompletableDeferred<Unit>()
    pseudos.pseudosByUser["user-1"] = "First user's pseudo"
    pseudos.pseudosByUser["user-2"] = "Second user's pseudo"
    pseudos.getGates["user-1"] = firstUserLoad
    val viewModel = createViewModel()
    advanceUntilIdle()
    assertEquals(listOf("user-1"), pseudos.requestedUserIds)

    auth.sessionState.value =
        AuthSession("user-2", "new@example.com", provider = SignInProvider.GOOGLE)
    advanceUntilIdle()
    firstUserLoad.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf("user-1"), pseudos.cancelledUserIds)
    assertEquals("Second user's pseudo", viewModel.state.value.pseudo)
    assertEquals("Second user's pseudo", viewModel.state.value.savedPseudo)
  }

  @Test
  fun savingThePseudoGoesThroughTheEditorAndShowsItAsSaved() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.updatePseudo("  New pseudo  ")
    viewModel.savePseudo()
    advanceUntilIdle()

    assertEquals("New pseudo", pseudos.stored)
    assertEquals("New pseudo", viewModel.state.value.savedPseudo)
    assertNull(viewModel.state.value.pseudoError)
  }

  @Test
  fun aLoadFailureBlocksSavingUntilTheLoadIsRetried() = runTest {
    pseudos.getFailure = IllegalStateException("offline")
    val viewModel = createViewModel()
    advanceUntilIdle()
    assertEquals(PseudoEditError.LOAD_FAILED, viewModel.state.value.pseudoError)

    viewModel.updatePseudo("Blocked")
    assertFalse(viewModel.state.value.canSavePseudo)

    pseudos.getFailure = null
    pseudos.stored = "Existing"
    viewModel.retryLoadPseudo()
    advanceUntilIdle()

    assertEquals("Existing", viewModel.state.value.pseudo)
    assertNull(viewModel.state.value.pseudoError)
  }

  @Test
  fun aTakenPseudoAndAFailedSaveShowTheirOwnErrors() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()
    pseudos.setFailure = AuthException(AuthError.PSEUDO_TAKEN)
    viewModel.updatePseudo("Taken")
    viewModel.savePseudo()
    advanceUntilIdle()
    assertEquals(PseudoEditError.PSEUDO_TAKEN, viewModel.state.value.pseudoError)

    pseudos.setFailure = IllegalStateException("offline")
    viewModel.savePseudo()
    advanceUntilIdle()
    assertEquals(PseudoEditError.SAVE_FAILED, viewModel.state.value.pseudoError)
  }

  @Test
  fun theSavePseudoRuleIsTheSharedOneWhateverTheErrorIs() {
    val changed = EditProfileUiState(pseudo = "New", savedPseudo = "Old")

    assertTrue(changed.canSavePseudo)
    assertFalse(changed.copy(pseudo = "Old").canSavePseudo)
    assertFalse(changed.copy(isLoadingPseudo = true).canSavePseudo)
    assertFalse(changed.copy(isSavingPseudo = true).canSavePseudo)
    assertFalse(changed.copy(pseudoError = PseudoEditError.LOAD_FAILED).canSavePseudo)
    assertTrue(changed.copy(pseudoError = PseudoEditError.SAVE_FAILED).canSavePseudo)
    assertTrue(changed.copy(pseudoError = PseudoEditError.PSEUDO_TAKEN).canSavePseudo)
  }

  @Test
  fun changingThePhotoUploadsItAndRefreshesTheSession() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.changePhoto("content://a", fromCamera = false)
    advanceUntilIdle()

    assertEquals(listOf("user-1" to File("copy-a")), photos.uploads)
    assertEquals(1, auth.refreshes)
    assertFalse(viewModel.state.value.isUploadingPhoto)
  }

  @Test
  fun aFailedPhotoUploadCanBeRetried() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()
    photos.next = { Result.failure(IllegalStateException("offline")) }

    viewModel.changePhoto("content://a", fromCamera = false)
    advanceUntilIdle()
    assertEquals(ProfilePhotoError.UPLOAD_FAILED, viewModel.state.value.photoError)

    photos.next = { Result.success("url") }
    viewModel.retryPhotoUpload()
    advanceUntilIdle()

    assertNull(viewModel.state.value.photoError)
    assertEquals(2, photos.uploads.size)
  }

  @Test
  fun aPhotoUploadThatNeverEndsFailsAfterTheSharedTimeout() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()
    photos.next = { CompletableDeferred<Result<String>>().await() }

    viewModel.changePhoto("content://a", fromCamera = false)
    advanceTimeBy(UPLOAD_TIMEOUT_MS - 1)
    runCurrent()
    assertTrue(viewModel.state.value.isUploadingPhoto)

    advanceTimeBy(1)
    runCurrent()
    assertEquals(ProfilePhotoError.UPLOAD_FAILED, viewModel.state.value.photoError)
    assertFalse(viewModel.state.value.isUploadingPhoto)
  }

  @Test
  fun aFailedPhotoOfOneAccountIsNotRetriedAsTheNextAccount() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()
    photos.next = { Result.failure(IllegalStateException("offline")) }
    viewModel.changePhoto("content://a", fromCamera = false)
    advanceUntilIdle()
    assertEquals(ProfilePhotoError.UPLOAD_FAILED, viewModel.state.value.photoError)

    auth.sessionState.value =
        AuthSession("user-2", "new@example.com", provider = SignInProvider.GOOGLE)
    advanceUntilIdle()
    assertNull(viewModel.state.value.photoError)

    viewModel.retryPhotoUpload()
    advanceUntilIdle()

    assertEquals(1, photos.uploads.size)
    assertEquals(listOf(File("copy-a")), files.deleted)
  }

  @Test
  fun clearingTheViewModelStopsAnUploadAndDeletesItsCopy() = runTest {
    val store = ViewModelStore()
    val viewModel = createViewModel().also { store.put("edit_profile", it) }
    advanceUntilIdle()
    photos.next = { CompletableDeferred<Result<String>>().await() }
    viewModel.changePhoto("content://a", fromCamera = false)
    runCurrent()

    store.clear()
    advanceUntilIdle()

    assertEquals(listOf("upload cancelled", "delete copy-a"), events)
  }
}
