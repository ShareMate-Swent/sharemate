// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
package com.android.sharemate.ui.settings

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.auth.AuthError
import com.android.sharemate.model.auth.AuthException
import com.android.sharemate.model.auth.AuthSession
import com.android.sharemate.model.auth.SignInProvider
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.household.HouseholdRepository
import com.android.sharemate.model.household.InMemoryHouseholdRepository
import com.android.sharemate.model.incident.UPLOAD_TIMEOUT_MS
import com.android.sharemate.ui.profile.FakeAuthRepository
import com.android.sharemate.ui.profile.FakePersonalPhotoFiles
import com.android.sharemate.ui.profile.FakeProfilePhotoRepository
import com.android.sharemate.ui.profile.ProfilePhotoError
import com.android.sharemate.ui.profile.RecordingPseudoRepository
import java.io.File
import kotlinx.coroutines.CancellationException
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

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private val household =
      Household(id = "home", name = "Flat", inviteCode = "ABC123", memberIds = listOf("user-1"))
  private val googleSession =
      AuthSession(
          uid = "user-1",
          email = "user@example.com",
          displayName = "Inge",
          photoUrl = "https://example.org/photo.png",
          provider = SignInProvider.GOOGLE)
  private lateinit var auth: FakeAuthRepository
  private lateinit var households: RecordingHouseholdRepository
  private lateinit var pseudos: RecordingPseudoRepository

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    auth = FakeAuthRepository(googleSession)
    households = RecordingHouseholdRepository()
    pseudos = RecordingPseudoRepository("Inge")
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private val events = mutableListOf<String>()
  private val photos = FakeProfilePhotoRepository(events)
  private val files = FakePersonalPhotoFiles(events)

  private fun createViewModel(current: Household = household) =
      SettingsViewModel(auth, households, pseudos, current, photos, files)

  @Test
  fun showsTheLoadedHouseholdAtOnceAndThenTheProfile() = runTest {
    val viewModel = createViewModel()

    assertEquals(
        SettingsUiState(householdName = "Flat", memberCount = 1, inviteCode = "ABC123"),
        viewModel.state.value)

    advanceUntilIdle()

    assertEquals(
        SettingsUiState(
            email = "user@example.com",
            displayName = "Inge",
            photoUrl = "https://example.org/photo.png",
            provider = SignInProvider.GOOGLE,
            householdName = "Flat",
            memberCount = 1,
            inviteCode = "ABC123",
            pseudo = "Inge",
            savedPseudo = "Inge"),
        viewModel.state.value)
  }

  @Test
  fun cancellationDuringARefreshKeepsTheLoadedHousehold() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()
    households.failure = CancellationException("cancelled")
    viewModel.refreshHousehold()
    advanceUntilIdle()

    assertEquals("Flat", viewModel.state.value.householdName)
  }

  @Test
  fun refetchesTheHouseholdSoTheMemberCountIsCurrent() = runTest {
    households.latest = household.copy(name = "New flat", memberIds = listOf("user-1", "user-2"))
    val viewModel = createViewModel()
    advanceUntilIdle()

    assertEquals(listOf("home"), households.requestedIds)
    assertEquals("New flat", viewModel.state.value.householdName)
    assertEquals(2, viewModel.state.value.memberCount)

    households.latest = household.copy(memberIds = listOf("user-1", "user-2", "user-3"))
    viewModel.refreshHousehold()
    advanceUntilIdle()

    assertEquals(3, viewModel.state.value.memberCount)
  }

  @Test
  fun exposesTheFridgeTypeOfTheLoadedAndRefetchedHousehold() = runTest {
    val privateHousehold = household.copy(type = FridgeType.PRIVATE)
    households.latest = privateHousehold
    val viewModel = createViewModel(privateHousehold)

    assertEquals(FridgeType.PRIVATE, viewModel.state.value.fridgeType)

    households.latest = household.copy(type = FridgeType.SHARED)
    advanceUntilIdle()

    assertEquals(FridgeType.SHARED, viewModel.state.value.fridgeType)
  }

  @Test
  fun keepsTheLoadedHouseholdWhenTheFetchFailsOrFindsNothing() = runTest {
    households.failure = IllegalStateException("offline")
    val viewModel = createViewModel()
    advanceUntilIdle()

    assertEquals("Flat", viewModel.state.value.householdName)
    assertEquals(1, viewModel.state.value.memberCount)

    households.failure = null
    households.latest = null
    viewModel.refreshHousehold()
    advanceUntilIdle()

    assertEquals("Flat", viewModel.state.value.householdName)
    assertEquals("ABC123", viewModel.state.value.inviteCode)
  }

  @Test
  fun doesNotStartASecondFetchWhileOneIsRunning() = runTest {
    households.gate = CompletableDeferred()
    val viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.refreshHousehold()
    advanceUntilIdle()
    assertEquals(1, households.requestedIds.size)

    households.gate?.complete(Unit)
    advanceUntilIdle()
    viewModel.refreshHousehold()
    advanceUntilIdle()
    assertEquals(2, households.requestedIds.size)
  }

  @Test
  fun followsSessionChangesAndKeepsTheLastProfileAfterSignOut() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    auth.sessionState.value =
        AuthSession("user-1", "other@example.com", provider = SignInProvider.EMAIL)
    advanceUntilIdle()

    assertEquals("other@example.com", viewModel.state.value.email)
    assertEquals(null, viewModel.state.value.displayName)
    assertEquals(null, viewModel.state.value.photoUrl)
    assertEquals(SignInProvider.EMAIL, viewModel.state.value.provider)

    auth.signOut()
    advanceUntilIdle()

    assertEquals("other@example.com", viewModel.state.value.email)
    assertEquals(SignInProvider.EMAIL, viewModel.state.value.provider)
  }

  @Test
  fun cancelsThePreviousUsersPseudoLoadAfterAnAccountSwitch() = runTest {
    val firstUserLoad = CompletableDeferred<Unit>()
    pseudos.pseudosByUser["user-1"] = "First user's pseudo"
    pseudos.pseudosByUser["user-2"] = "Second user's pseudo"
    pseudos.getGates["user-1"] = firstUserLoad
    val viewModel = createViewModel()
    advanceUntilIdle()

    assertEquals(listOf("user-1"), pseudos.requestedUserIds)

    viewModel.switchGoogleAccount { "new-token" }
    advanceUntilIdle()

    assertEquals(listOf("user-1"), pseudos.cancelledUserIds)
    assertEquals("Second user's pseudo", viewModel.state.value.pseudo)
    assertFalse(viewModel.state.value.isLoadingPseudo)

    firstUserLoad.complete(Unit)
    advanceUntilIdle()

    assertEquals("Second user's pseudo", viewModel.state.value.pseudo)
    assertEquals("Second user's pseudo", viewModel.state.value.savedPseudo)
  }

  @Test
  fun switchingSignsInWithTheChosenAccountWithoutSigningOutFirst() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()
    auth.googleGate = CompletableDeferred()

    viewModel.switchGoogleAccount { "new-token" }
    advanceUntilIdle()

    assertTrue(viewModel.state.value.isSwitchingAccount)
    assertEquals(listOf("new-token"), auth.googleTokens)
    assertEquals("user-1", auth.sessionState.value?.uid)

    auth.googleGate?.complete(Unit)
    advanceUntilIdle()

    assertEquals("user-2", auth.sessionState.value?.uid)
    assertEquals("new@example.com", viewModel.state.value.email)
    assertFalse(viewModel.state.value.isSwitchingAccount)
    assertNull(viewModel.state.value.accountError)
  }

  @Test
  fun cancellingThePickerKeepsTheCurrentAccount() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.switchGoogleAccount { null }
    advanceUntilIdle()

    assertEquals(emptyList<String>(), auth.googleTokens)
    assertEquals(googleSession, auth.sessionState.value)
    assertFalse(viewModel.state.value.isSwitchingAccount)
    assertNull(viewModel.state.value.accountError)
  }

  @Test
  fun pickerFailuresReportGoogleAsUnavailable() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    for (failure in
        listOf(AuthException(AuthError.GOOGLE_UNAVAILABLE), IllegalStateException("no picker"))) {
      viewModel.switchGoogleAccount { throw failure }
      advanceUntilIdle()

      assertEquals(SettingsAccountError.GOOGLE_UNAVAILABLE, viewModel.state.value.accountError)
      assertFalse(viewModel.state.value.isSwitchingAccount)
    }
    assertEquals(emptyList<String>(), auth.googleTokens)
  }

  @Test
  fun signInFailuresKeepTheAccountAndExplainWhy() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()
    val cases =
        listOf(
            AuthException(AuthError.NETWORK) to SettingsAccountError.NETWORK,
            AuthException(AuthError.ACCOUNT_CONFLICT) to SettingsAccountError.SWITCH_FAILED,
            IllegalStateException("unexpected") to SettingsAccountError.SWITCH_FAILED)

    for ((failure, expected) in cases) {
      auth.googleFailure = failure
      viewModel.switchGoogleAccount { "new-token" }
      advanceUntilIdle()

      assertEquals(expected, viewModel.state.value.accountError)
      assertFalse(viewModel.state.value.isSwitchingAccount)
      assertEquals(googleSession, auth.sessionState.value)
    }
  }

  @Test
  fun blankTokenFailsWithoutSigningIn() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.switchGoogleAccount { " " }
    advanceUntilIdle()

    assertEquals(SettingsAccountError.SWITCH_FAILED, viewModel.state.value.accountError)
    assertEquals(emptyList<String>(), auth.googleTokens)
  }

  @Test
  fun aSecondSwitchIsIgnoredWhileOneRunsAndANewAttemptClearsTheError() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()
    auth.googleFailure = AuthException(AuthError.NETWORK)
    auth.googleGate = CompletableDeferred()

    viewModel.switchGoogleAccount { "first" }
    advanceUntilIdle()
    viewModel.switchGoogleAccount { "second" }
    advanceUntilIdle()
    assertEquals(listOf("first"), auth.googleTokens)

    auth.googleGate?.complete(Unit)
    advanceUntilIdle()
    assertEquals(SettingsAccountError.NETWORK, viewModel.state.value.accountError)

    auth.googleFailure = null
    auth.googleGate = CompletableDeferred()
    viewModel.switchGoogleAccount { "third" }
    advanceUntilIdle()
    assertNull(viewModel.state.value.accountError)
    assertTrue(viewModel.state.value.isSwitchingAccount)
  }

  @Test
  fun theSavePseudoRuleIsTheSharedOneWhateverTheSettingsErrorIs() {
    val changed = SettingsUiState(pseudo = "New", savedPseudo = "Old")

    assertTrue(changed.canSavePseudo)
    assertFalse(changed.copy(pseudo = "Old").canSavePseudo)
    assertFalse(changed.copy(isLoadingPseudo = true).canSavePseudo)
    assertFalse(changed.copy(isSavingPseudo = true).canSavePseudo)
    assertFalse(changed.copy(pseudoError = SettingsPseudoError.LOAD_FAILED).canSavePseudo)
    assertTrue(changed.copy(pseudoError = SettingsPseudoError.SAVE_FAILED).canSavePseudo)
    assertTrue(changed.copy(pseudoError = SettingsPseudoError.PSEUDO_TAKEN).canSavePseudo)
  }

  @Test
  fun savingThePseudoGoesThroughTheEditorAndShowsItAsSaved() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.updatePseudo("New")
    viewModel.savePseudo()
    advanceUntilIdle()

    assertEquals("New", pseudos.stored)
    assertEquals("New", viewModel.state.value.savedPseudo)
  }

  @Test
  fun showsEachPseudoFailureAsItsSettingsError() = runTest {
    pseudos.getFailure = IllegalStateException("offline")
    val viewModel = createViewModel()
    advanceUntilIdle()
    assertEquals(SettingsPseudoError.LOAD_FAILED, viewModel.state.value.pseudoError)

    pseudos.getFailure = null
    viewModel.retryLoadPseudo()
    advanceUntilIdle()
    pseudos.setFailure = IllegalStateException("offline")
    viewModel.updatePseudo("Other")
    viewModel.savePseudo()
    advanceUntilIdle()
    assertEquals(SettingsPseudoError.SAVE_FAILED, viewModel.state.value.pseudoError)

    pseudos.setFailure = AuthException(AuthError.PSEUDO_TAKEN)
    viewModel.savePseudo()
    advanceUntilIdle()
    assertEquals(SettingsPseudoError.PSEUDO_TAKEN, viewModel.state.value.pseudoError)
  }

  @Test
  fun changingThePhotoUploadsItAndRefreshesTheSessionThroughTheUploader() = runTest {
    val viewModel = createViewModel()
    advanceUntilIdle()

    viewModel.changePhoto("content://a", fromCamera = false)
    advanceUntilIdle()

    assertEquals(listOf("user-1" to File("copy-a")), photos.uploads)
    assertEquals(1, auth.refreshes)
    assertFalse(viewModel.state.value.isUploadingPhoto)
  }

  @Test
  fun aFailedPhotoUploadCanBeRetriedAndShowsItsError() = runTest {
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
  fun clearingTheViewModelStopsAnUploadAndDeletesItsCopy() = runTest {
    val store = ViewModelStore()
    val viewModel = createViewModel().also { store.put("settings", it) }
    advanceUntilIdle()
    photos.next = { CompletableDeferred<Result<String>>().await() }
    viewModel.changePhoto("content://a", fromCamera = false)
    runCurrent()

    store.clear()
    advanceUntilIdle()

    assertEquals(listOf("upload cancelled", "delete copy-a"), events)
  }

  private inner class RecordingHouseholdRepository :
      HouseholdRepository by InMemoryHouseholdRepository() {
    val requestedIds = mutableListOf<String>()
    var latest: Household? = household
    var failure: Exception? = null
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun getHousehold(householdId: String): Household? {
      requestedIds += householdId
      gate?.await()
      failure?.let { throw it }
      return latest
    }
  }
}
