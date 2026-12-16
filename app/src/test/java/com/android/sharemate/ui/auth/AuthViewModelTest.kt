// Co-authored-by: Copilot App <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.auth

import com.android.sharemate.model.auth.AuthError
import com.android.sharemate.model.auth.AuthException
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.auth.AuthSession
import com.android.sharemate.model.text.TextLimits
import com.android.sharemate.model.user.MAX_PSEUDO_LENGTH
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AuthViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private lateinit var repository: FakeAuthRepository
  private lateinit var viewModel: AuthViewModel

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    repository = FakeAuthRepository()
    viewModel = AuthViewModel(repository)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun waitsForInitialSessionBeforeAllowingSubmission() = runTest {
    fillLogin()
    viewModel.submit()
    advanceUntilIdle()
    assertTrue(viewModel.state.value.isRestoringSession)
    assertTrue(repository.calls.isEmpty())
    repository.sessions.emit(null)
    advanceUntilIdle()
    assertFalse(viewModel.state.value.isRestoringSession)
  }

  @Test
  fun restoresPersistedSessionWithoutCredentials() = runTest {
    fillLogin()
    repository.sessions.emit(AuthSession("existing-user", "student@example.org"))
    advanceUntilIdle()
    assertEquals("existing-user", viewModel.state.value.session?.uid)
    assertEquals("", viewModel.state.value.password)
    viewModel.submit()
    advanceUntilIdle()
    assertTrue(repository.calls.isEmpty())
  }

  @Test
  fun rejectsBlankOrMalformedEmailWithoutCallingRepository() = runTest {
    ready()
    for (email in listOf("", " ", "student", "student@", "@example.org", "a b@example.org")) {
      fillLogin(email)
      viewModel.submit()
      assertEquals(AuthUiError.INVALID_EMAIL, viewModel.state.value.error)
    }
    assertTrue(repository.calls.isEmpty())
  }

  @Test
  fun requiresPasswordButAllowsShortExistingLoginPassword() = runTest {
    ready()
    fillLogin(password = "")
    viewModel.submit()
    assertEquals(AuthUiError.PASSWORD_REQUIRED, viewModel.state.value.error)
    fillLogin(password = "abc")
    viewModel.submit()
    advanceUntilIdle()
    assertEquals(listOf(Attempt(false, "student@example.org", "abc")), repository.calls)
  }

  @Test
  fun trimsEmailButPreservesPasswordSpaces() = runTest {
    ready()
    fillLogin("  student@example.org  ", " secret ")
    viewModel.submit()
    advanceUntilIdle()
    assertEquals(Attempt(false, "student@example.org", " secret "), repository.calls.single())
  }

  @Test
  fun signupChecksPasswordThresholdAndConfirmation() = runTest {
    ready()
    viewModel.switchMode()
    viewModel.updateEmail("student@example.org")
    viewModel.updatePseudo("  Student  ")
    viewModel.submit()
    assertEquals(AuthUiError.PASSWORD_REQUIRED, viewModel.state.value.error)
    viewModel.updatePassword("secret")
    viewModel.updateConfirmPassword("secret")
    viewModel.updatePseudo(" ")
    assertNull(viewModel.state.value.error)
    viewModel.submit()
    assertEquals(AuthUiError.PSEUDO_REQUIRED, viewModel.state.value.error)
    assertTrue(repository.calls.isEmpty())
    viewModel.updatePseudo("  Student  ")
    for (password in listOf("12345", "123456", "1234567")) {
      fillLogin(password = password)
      viewModel.updateConfirmPassword(password)
      viewModel.submit()
      advanceUntilIdle()
      if (password.length == 5) assertEquals(AuthUiError.WEAK_PASSWORD, viewModel.state.value.error)
      else {
        repository.sessions.emit(AuthSession("new-user", "student@example.org"))
        advanceUntilIdle()
        assertEquals("Student", viewModel.state.value.session?.displayName)
        repository.sessions.emit(AuthSession("new-user", "student@example.org"))
        advanceUntilIdle()
        assertEquals("Student", viewModel.state.value.session?.displayName)
        ready()
      }
    }
    assertEquals(listOf("123456", "1234567"), repository.calls.map { it.password })
    assertTrue(repository.calls.all { it.signup })
    assertTrue(repository.calls.all { it.pseudo == "Student" })
    viewModel.updatePassword("1234567")
    viewModel.updateConfirmPassword("different")
    viewModel.submit()
    assertEquals(AuthUiError.PASSWORD_MISMATCH, viewModel.state.value.error)
    assertEquals(2, repository.calls.size)
  }

  @Test
  fun pseudoValidationRejectsInvisibleOnlyAndOverlongValues() = runTest {
    ready()
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin()
    viewModel.updateConfirmPassword("secret")

    for (pseudo in listOf(" ", "\u200B", "\u00A0\u200D", "\u0301", "\uDB40\uDC01")) {
      viewModel.updatePseudo(pseudo)
      viewModel.submit()
      assertEquals(AuthUiError.PSEUDO_REQUIRED, viewModel.state.value.error)
      assertTrue(repository.calls.isEmpty())
    }

    viewModel.updatePseudo("😀".repeat(MAX_PSEUDO_LENGTH + 1))
    viewModel.submit()
    assertEquals(AuthUiError.PSEUDO_TOO_LONG, viewModel.state.value.error)
    assertTrue(repository.calls.isEmpty())

    viewModel.updatePseudo("😀".repeat(MAX_PSEUDO_LENGTH))
    viewModel.submit()
    advanceUntilIdle()
    assertTrue(viewModel.state.value.isLoading)
    repository.sessions.emit(AuthSession("new-user", "student@example.org"))
    advanceUntilIdle()
    assertNull(viewModel.state.value.error)
    assertEquals("😀".repeat(MAX_PSEUDO_LENGTH), repository.calls.single().pseudo)
  }

  @Test
  fun aHugePseudoPasteIsCutWithoutSplittingAnEmoji() = runTest {
    ready()
    val limit = MAX_PSEUDO_LENGTH * TextLimits.OVERFLOW_FACTOR

    viewModel.updatePseudo("😀".repeat(limit))
    assertEquals("😀".repeat(limit), viewModel.state.value.pseudo)

    viewModel.updatePseudo("😀".repeat(limit + 1))
    assertEquals("😀".repeat(limit), viewModel.state.value.pseudo)

    viewModel.updatePseudo("x".repeat(100_000))
    assertEquals(limit, viewModel.state.value.pseudo.length)
  }

  @Test
  fun duplicatePseudoPromptsForAUniqueReplacementWithoutRepeatingSignup() = runTest {
    ready()
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin()
    viewModel.updateConfirmPassword("secret")
    viewModel.updatePseudo("Alex")
    viewModel.submit()
    advanceUntilIdle()
    repository.sessions.emit(AuthSession("user-1", "student@example.org"))
    advanceUntilIdle()
    assertEquals("Alex", viewModel.state.value.session?.displayName)

    viewModel.signOut()
    advanceUntilIdle()
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin()
    viewModel.updateConfirmPassword("secret")
    viewModel.updatePseudo("alex")
    repository.sessionOnSignUp = AuthSession("user-2", "student@example.org")
    repository.signUpFailureAfterSession = AuthException(AuthError.PSEUDO_TAKEN)
    repository.profileUpdateFailure = AuthException(AuthError.PSEUDO_TAKEN)
    viewModel.submit()
    advanceUntilIdle()

    assertEquals(AuthUiError.PSEUDO_TAKEN, viewModel.state.value.error)
    assertEquals("alex", viewModel.state.value.pseudo)
    assertEquals("user-2", viewModel.state.value.pendingProfileUpdate?.uid)

    repository.profileUpdateFailure = null
    viewModel.updatePseudo("Alex Two")
    viewModel.submit()
    advanceUntilIdle()

    assertEquals(2, repository.calls.size)
    assertEquals(listOf("Alex", "alex"), repository.calls.map { it.pseudo })
    assertEquals(listOf("alex", "Alex Two"), repository.profileUpdateCalls)
    assertNull(viewModel.state.value.pendingProfileUpdate)
    assertEquals("Alex Two", viewModel.state.value.session?.displayName)
  }

  @Test
  fun partialSignUpRetriesProfileUpdateWithoutRepeatingAccountCreation() = runTest {
    ready()
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin()
    viewModel.updatePseudo("  Student  ")
    viewModel.updateConfirmPassword("secret")
    repository.sessionOnSignUp = AuthSession("new-user", "student@example.org")
    repository.signUpFailureAfterSession = AuthException(AuthError.NETWORK)

    viewModel.submit()
    advanceUntilIdle()

    assertEquals(1, repository.calls.size)
    assertEquals(listOf("Student"), repository.profileUpdateCalls)
    assertEquals("Student", viewModel.state.value.session?.displayName)
    assertFalse(viewModel.state.value.isLoading)
    assertNull(viewModel.state.value.error)
  }

  @Test
  fun failedProfileUpdateKeepsPseudoAndRetriesOnlyProfileStep() = runTest {
    ready()
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin()
    viewModel.updatePseudo("Student")
    viewModel.updateConfirmPassword("secret")
    repository.sessionOnSignUp = AuthSession("new-user", "student@example.org")
    repository.signUpFailureAfterSession = AuthException(AuthError.NETWORK)
    repository.profileUpdateFailure = AuthException(AuthError.NETWORK)

    viewModel.submit()
    advanceUntilIdle()

    assertEquals(1, repository.calls.size)
    assertEquals("Student", viewModel.state.value.pseudo)
    assertEquals(
        PendingProfileUpdate("new-user", "Student"), viewModel.state.value.pendingProfileUpdate)
    assertEquals(AuthUiError.NETWORK, viewModel.state.value.error)
    assertFalse(viewModel.state.value.isLoading)

    repository.profileUpdateFailure = null
    viewModel.submit()
    advanceUntilIdle()

    assertEquals(1, repository.calls.size)
    assertEquals(listOf("Student", "Student"), repository.profileUpdateCalls)
    assertNull(viewModel.state.value.pendingProfileUpdate)
    assertNull(viewModel.state.value.error)
    assertEquals("Student", viewModel.state.value.session?.displayName)
  }

  @Test
  fun failedProfileRetryKeepsPseudoOnTheCurrentSession() = runTest {
    ready()
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin()
    viewModel.updatePseudo("Student")
    viewModel.updateConfirmPassword("secret")
    repository.sessionOnSignUp = AuthSession("new-user", "student@example.org")
    repository.signUpFailureAfterSession = AuthException(AuthError.NETWORK)
    repository.profileUpdateFailure = AuthException(AuthError.UNKNOWN)

    viewModel.submit()
    advanceUntilIdle()

    assertEquals(listOf("Student"), repository.profileUpdateCalls)
    assertNull(viewModel.state.value.session?.displayName)
    assertEquals(
        PendingProfileUpdate("new-user", "Student"), viewModel.state.value.pendingProfileUpdate)
    assertEquals(AuthUiError.NETWORK, viewModel.state.value.error)
    assertFalse(viewModel.state.value.isLoading)
  }

  @Test
  fun switchingModeClearsPasswordsAndValidationErrors() = runTest {
    ready()
    fillLogin(email = "invalid")
    viewModel.updateConfirmPassword("secret")
    viewModel.submit()
    viewModel.switchMode()
    assertEquals(AuthMode.SIGN_UP, viewModel.state.value.mode)
    assertEquals("", viewModel.state.value.password)
    assertEquals("", viewModel.state.value.confirmPassword)
    assertNull(viewModel.state.value.error)
    viewModel.switchMode()
    assertEquals(AuthMode.LOGIN, viewModel.state.value.mode)
  }

  @Test
  fun selectModeIsExplicitAndAlwaysClearsOldSecretsAndErrors() = runTest {
    ready()
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin(email = "invalid")
    viewModel.updateConfirmPassword("secret")
    viewModel.submit()
    assertEquals(AuthUiError.INVALID_EMAIL, viewModel.state.value.error)
    viewModel.selectMode(AuthMode.SIGN_UP)
    assertEquals(AuthMode.SIGN_UP, viewModel.state.value.mode)
    assertEquals("", viewModel.state.value.password)
    assertEquals("", viewModel.state.value.confirmPassword)
    assertNull(viewModel.state.value.error)
    viewModel.selectMode(AuthMode.LOGIN)
    assertEquals(AuthMode.LOGIN, viewModel.state.value.mode)
    assertTrue(repository.calls.isEmpty())
  }

  @Test
  fun resetFormClearsSecretsAndErrorsWithoutChangingEmailOrMode() = runTest {
    ready()
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin()
    viewModel.updatePseudo("Student")
    viewModel.updateConfirmPassword("different")
    viewModel.submit()
    assertEquals(AuthUiError.PASSWORD_MISMATCH, viewModel.state.value.error)
    viewModel.resetForm()
    assertEquals("student@example.org", viewModel.state.value.email)
    assertEquals(AuthMode.SIGN_UP, viewModel.state.value.mode)
    assertEquals("", viewModel.state.value.password)
    assertEquals("", viewModel.state.value.confirmPassword)
    assertNull(viewModel.state.value.error)
    assertNull(viewModel.state.value.session)
    assertTrue(repository.calls.isEmpty())
  }

  @Test
  fun successfulSessionClearsSecretsAndExternalSignoutClosesSession() = runTest {
    ready()
    fillLogin()
    viewModel.updateConfirmPassword("secret")
    viewModel.submit()
    advanceUntilIdle()
    assertNull(viewModel.state.value.session)
    repository.sessions.emit(AuthSession("new-user", "student@example.org"))
    advanceUntilIdle()
    assertEquals("", viewModel.state.value.password)
    assertEquals("", viewModel.state.value.confirmPassword)
    repository.sessions.emit(null)
    advanceUntilIdle()
    assertNull(viewModel.state.value.session)
  }

  @Test
  fun sessionRefreshPreservesNameForSameUserButDoesNotLeakItToAnotherUser() = runTest {
    ready()
    repository.sessions.emit(AuthSession("unnamed-user", "unnamed@example.org"))
    advanceUntilIdle()
    repository.sessions.emit(AuthSession("unnamed-user", "unnamed@example.org"))
    advanceUntilIdle()
    assertNull(viewModel.state.value.session?.displayName)

    repository.sessions.emit(AuthSession("first-user", "first@example.org", displayName = "First"))
    advanceUntilIdle()
    repository.sessions.emit(AuthSession("first-user", "first@example.org", displayName = "  "))
    advanceUntilIdle()
    assertEquals("First", viewModel.state.value.session?.displayName)

    repository.sessions.emit(AuthSession("second-user", "second@example.org"))
    advanceUntilIdle()
    assertNull(viewModel.state.value.session?.displayName)

    repository.sessions.emit(null)
    advanceUntilIdle()
    assertNull(viewModel.state.value.session)
  }

  @Test
  fun displayNameMergeKeepsOnlyAValidNameFromTheSameUser() {
    val observed = AuthSession("user", "user@example.org")
    assertEquals(
        "Household",
        mergeDisplayName(observed.copy(displayName = "Household"), observed).displayName,
    )
    assertNull(
        mergeDisplayName(AuthSession("other", "other@example.org", "Other"), observed).displayName,
    )
    assertNull(
        mergeDisplayName(observed.copy(displayName = " "), observed).displayName,
    )
    assertEquals(
        "Observed",
        mergeDisplayName(
                observed.copy(displayName = "Old"), observed.copy(displayName = "Observed"))
            .displayName,
    )
  }

  @Test
  fun displayNameUpdateDoesNotRestoreAChangedOrMissingSession() {
    val original = AuthUiState(session = AuthSession("user", "user@example.org"))
    assertEquals(
        "Student",
        original.withDisplayNameForUid("user", "Student").session?.displayName,
    )
    val signedOut = original.copy(session = null)
    assertSame(signedOut, signedOut.withDisplayNameForUid("user", "Student"))
    val switchedUser = original.copy(session = AuthSession("other", "other@example.org"))
    assertSame(switchedUser, switchedUser.withDisplayNameForUid("user", "Student"))
  }

  @Test
  fun domainFailuresAreSafeAndCanBeRetried() = runTest {
    ready()
    fillLogin()
    for (error in AuthError.values()) {
      repository.failure = AuthException(error)
      viewModel.submit()
      advanceUntilIdle()
      assertEquals(AuthUiError.valueOf(error.name), viewModel.state.value.error)
      assertFalse(viewModel.state.value.isLoading)
      assertNull(viewModel.state.value.session)
    }
    repository.failure = null
    viewModel.submit()
    advanceUntilIdle()
    assertNull(viewModel.state.value.error)
  }

  @Test
  fun unexpectedFailureDoesNotExposeExceptionMessage() = runTest {
    ready()
    fillLogin()
    repository.failure = IllegalStateException("sensitive server response")
    viewModel.submit()
    advanceUntilIdle()
    assertEquals(AuthUiError.UNKNOWN, viewModel.state.value.error)
    assertFalse(viewModel.state.value.isLoading)
  }

  @Test
  fun pendingRequestCannotBeSubmittedTwiceOrEdited() = runTest {
    ready()
    fillLogin()
    val gate = CompletableDeferred<Unit>()
    repository.gate = gate
    viewModel.submit()
    viewModel.submit()
    advanceUntilIdle()
    assertTrue(viewModel.state.value.isLoading)
    viewModel.switchMode()
    viewModel.selectMode(AuthMode.SIGN_UP)
    viewModel.resetForm()
    viewModel.updateEmail("changed@example.org")
    viewModel.updatePassword("changed")
    viewModel.signOut()
    assertEquals(AuthMode.LOGIN, viewModel.state.value.mode)
    assertEquals("student@example.org", viewModel.state.value.email)
    assertEquals("secret", viewModel.state.value.password)
    assertEquals(1, repository.calls.size)
    assertEquals(0, repository.signOutCalls)
    repository.sessions.emit(AuthSession("user", "student@example.org"))
    advanceUntilIdle()
    assertTrue(viewModel.state.value.isLoading)
    gate.complete(Unit)
    advanceUntilIdle()
    assertFalse(viewModel.state.value.isLoading)
  }

  @Test
  fun cancellationDoesNotBecomeAnAuthenticationError() = runTest {
    ready()
    fillLogin()
    repository.failure = kotlinx.coroutines.CancellationException("cancelled")
    viewModel.submit()
    advanceUntilIdle()
    assertNull(viewModel.state.value.error)
    assertFalse(viewModel.state.value.isLoading)
  }

  @Test
  fun signingOutClearsSessionAndForm() = runTest {
    repository.sessions.emit(AuthSession("user", "student@example.org"))
    advanceUntilIdle()
    viewModel.updateEmail("student@example.org")
    viewModel.signOut()
    advanceUntilIdle()
    assertEquals(1, repository.signOutCalls)
    assertNull(viewModel.state.value.session)
    assertEquals("", viewModel.state.value.email)
    assertFalse(viewModel.state.value.isRestoringSession)
  }

  @Test
  fun successfulRequestWaitsForSessionBeforeUnlockingForm() = runTest {
    ready()
    for (mode in AuthMode.values()) {
      viewModel.selectMode(mode)
      if (mode == AuthMode.SIGN_UP) viewModel.updatePseudo("Student")
      fillLogin()
      viewModel.updateConfirmPassword("secret")
      val previousCalls = repository.calls.size
      viewModel.submit()
      advanceUntilIdle()
      assertTrue(viewModel.state.value.isLoading)
      assertNull(viewModel.state.value.session)
      viewModel.submit()
      viewModel.updatePassword("changed")
      advanceUntilIdle()
      assertEquals(previousCalls + 1, repository.calls.size)
      assertEquals("secret", viewModel.state.value.password)
      repository.sessions.emit(AuthSession("user", "student@example.org"))
      advanceUntilIdle()
      assertFalse(viewModel.state.value.isLoading)
      assertEquals("user", viewModel.state.value.session?.uid)
      assertEquals("", viewModel.state.value.password)
      assertEquals("", viewModel.state.value.confirmPassword)
      viewModel.signOut()
      advanceUntilIdle()
    }
  }

  @Test
  fun signupRefusesANewPasswordOverTheLimitAndAcceptsOneAtTheLimit() = runTest {
    ready()
    viewModel.switchMode()
    viewModel.updateEmail("student@example.org")
    viewModel.updatePseudo("Student")
    for (password in
        listOf("a".repeat(TextLimits.PASSWORD + 1), "😀".repeat(TextLimits.PASSWORD + 1))) {
      viewModel.updatePassword(password)
      viewModel.updateConfirmPassword(password)
      viewModel.submit()
      advanceUntilIdle()
      assertEquals(AuthUiError.PASSWORD_TOO_LONG, viewModel.state.value.error)
      assertFalse(viewModel.state.value.isLoading)
    }
    assertTrue(repository.calls.isEmpty())
    val limit = "a".repeat(TextLimits.PASSWORD)
    viewModel.updatePassword(limit)
    viewModel.updateConfirmPassword(limit)
    viewModel.submit()
    advanceUntilIdle()
    assertNull(viewModel.state.value.error)
    assertEquals(listOf(limit), repository.calls.map { it.password })
  }

  @Test
  fun tooLongPasswordIsReportedAfterTheLengthAndBeforeTheConfirmation() = runTest {
    ready()
    viewModel.switchMode()
    viewModel.updateEmail("student@example.org")
    viewModel.updatePseudo("Student")
    viewModel.updatePassword("a".repeat(TextLimits.PASSWORD + 1))
    viewModel.updateConfirmPassword("different")
    viewModel.submit()
    assertEquals(AuthUiError.PASSWORD_TOO_LONG, viewModel.state.value.error)
    viewModel.updatePassword("short")
    viewModel.submit()
    assertEquals(AuthUiError.WEAK_PASSWORD, viewModel.state.value.error)
  }

  @Test
  fun loginSendsALongPasswordAsTypedSoOlderAccountsCanStillLogIn() = runTest {
    ready()
    val password = "p".repeat(TextLimits.PASSWORD * 2)
    fillLogin(password = password)
    viewModel.submit()
    advanceUntilIdle()
    assertEquals(listOf(password), repository.calls.map { it.password })
    assertFalse(repository.calls.single().signup)
  }

  @Test
  fun pastedEmailIsCutToTheLimit() = runTest {
    ready()
    viewModel.updateEmail("e".repeat(TextLimits.EMAIL * 3))
    assertEquals("e".repeat(TextLimits.EMAIL), viewModel.state.value.email)
    viewModel.updateEmail("e".repeat(TextLimits.EMAIL))
    assertEquals("e".repeat(TextLimits.EMAIL), viewModel.state.value.email)
    viewModel.updateEmail("a@b.co")
    assertEquals("a@b.co", viewModel.state.value.email)
  }

  @Test
  fun emailSignUpOffersThePhotoStepUntilItIsFinished() = runTest {
    ready()
    fillSignUp()
    viewModel.submit()
    advanceUntilIdle()
    assertNull(viewModel.state.value.profilePhotoStepUid)
    repository.sessions.emit(AuthSession("new-user", "student@example.org"))
    advanceUntilIdle()
    assertEquals("new-user", viewModel.state.value.profilePhotoStepUid)
    viewModel.finishProfilePhotoStep()
    assertNull(viewModel.state.value.profilePhotoStepUid)
    assertEquals(1, repository.refreshCalls)
  }

  @Test
  fun recoveredSignUpOffersThePhotoStepWithOrWithoutAPendingName() = runTest {
    ready()
    for (nameFailure in listOf(null, AuthException(AuthError.NETWORK))) {
      repository.sessionOnSignUp = AuthSession("new-user", "student@example.org")
      repository.signUpFailureAfterSession = AuthException(AuthError.NETWORK)
      repository.profileUpdateFailure = nameFailure
      fillSignUp()
      viewModel.submit()
      advanceUntilIdle()
      assertEquals("new-user", viewModel.state.value.profilePhotoStepUid)
      assertEquals(nameFailure != null, viewModel.state.value.pendingProfileUpdate != null)
      viewModel.signOut()
      advanceUntilIdle()
      assertNull(viewModel.state.value.profilePhotoStepUid)
    }
  }

  @Test
  fun signInNeverOffersThePhotoStepAndAnotherSessionClearsIt() = runTest {
    ready()
    fillLogin()
    viewModel.submit()
    advanceUntilIdle()
    repository.sessions.emit(AuthSession("user", "student@example.org"))
    advanceUntilIdle()
    assertNull(viewModel.state.value.profilePhotoStepUid)
    viewModel.signOut()
    advanceUntilIdle()
    repository.sessionOnSignUp = AuthSession("new-user", "student@example.org")
    fillSignUp()
    viewModel.submit()
    advanceUntilIdle()
    repository.sessions.emit(
        AuthSession("new-user", "student@example.org", displayName = "Student"))
    advanceUntilIdle()
    assertEquals("new-user", viewModel.state.value.profilePhotoStepUid)
    repository.sessions.emit(AuthSession("other-user", "other@example.org"))
    advanceUntilIdle()
    assertNull(viewModel.state.value.profilePhotoStepUid)
  }

  private suspend fun ready() {
    repository.sessions.emit(null)
    dispatcher.scheduler.advanceUntilIdle()
  }

  private fun fillSignUp() {
    viewModel.selectMode(AuthMode.SIGN_UP)
    fillLogin()
    viewModel.updatePseudo("Student")
    viewModel.updateConfirmPassword("secret")
  }

  private fun fillLogin(email: String = "student@example.org", password: String = "secret") {
    viewModel.updateEmail(email)
    viewModel.updatePassword(password)
  }

  private data class Attempt(
      val signup: Boolean,
      val email: String,
      val password: String,
      val pseudo: String? = null,
  )

  private class FakeAuthRepository : AuthRepository {
    val sessions = MutableSharedFlow<AuthSession?>(replay = 1)
    override val session: Flow<AuthSession?> = sessions
    val calls = mutableListOf<Attempt>()
    var failure: Exception? = null
    var gate: CompletableDeferred<Unit>? = null
    var signOutCalls = 0
    var sessionOnSignUp: AuthSession? = null
    var signUpFailureAfterSession: Exception? = null
    var profileUpdateFailure: Exception? = null
    val profileUpdateCalls = mutableListOf<String>()
    var refreshCalls = 0

    override fun refreshSession() {
      refreshCalls++
    }

    override suspend fun signIn(email: String, password: String) =
        authenticate(false, email, password)

    override suspend fun signUp(email: String, password: String, displayName: String) {
      authenticate(true, email, password, displayName)
      sessionOnSignUp?.let {
        sessions.emit(it)
        yield()
      }
      signUpFailureAfterSession?.let { throw it }
    }

    override suspend fun updateCurrentUserDisplayName(expectedUid: String, displayName: String) {
      profileUpdateCalls.add(displayName)
      profileUpdateFailure?.let { throw it }
    }

    private suspend fun authenticate(
        signup: Boolean,
        email: String,
        password: String,
        pseudo: String? = null,
    ) {
      calls.add(Attempt(signup, email, password, pseudo))
      gate?.await()
      failure?.let { throw it }
    }

    override suspend fun signInWithGoogle(idToken: String) =
        error("Google sign-in is not used by this fake")

    override fun signOut() {
      signOutCalls++
      sessions.tryEmit(null)
    }
  }
}
