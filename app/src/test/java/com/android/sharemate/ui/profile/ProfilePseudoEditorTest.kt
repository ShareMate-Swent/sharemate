// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.profile

import com.android.sharemate.model.auth.AuthError
import com.android.sharemate.model.auth.AuthException
import com.android.sharemate.model.user.MAX_PSEUDO_LENGTH
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Checks loading, editing and saving the pseudo, including every failure and account switch. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfilePseudoEditorTest {
  private val dispatcher = StandardTestDispatcher()
  /** Runs on the scheduler of `runTest`, so `advanceUntilIdle` runs its work. */
  private val scope = CoroutineScope(SupervisorJob() + dispatcher)
  private lateinit var pseudos: RecordingPseudoRepository
  private val reported = mutableListOf<PseudoEditState>()
  private var switching: Job? = null

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    pseudos = RecordingPseudoRepository("Inge")
  }

  @After
  fun tearDown() {
    scope.cancel()
    Dispatchers.resetMain()
  }

  /** An editor on the test scope, switched to [userId] unless it is null. */
  private fun createEditor(userId: String? = FIRST_USER): ProfilePseudoEditor {
    val editor = ProfilePseudoEditor(pseudos, scope) { reported += it }
    userId?.let { switchTo(editor, it) }
    return editor
  }

  /** Like the ViewModels: a new user cancels the switch of the previous one. */
  private fun switchTo(editor: ProfilePseudoEditor, userId: String) {
    switching?.cancel()
    switching = scope.launch { editor.switchUser(userId) }
  }

  @Test
  fun loadsTheSavedPseudoAndReportsEveryChange() = runTest {
    val editor = createEditor()
    advanceUntilIdle()

    assertEquals(PseudoEditState(pseudo = "Inge", savedPseudo = "Inge"), editor.state)
    assertEquals(editor.state, reported.last())
    assertTrue(reported.first().isLoading)
  }

  @Test
  fun readsTheNewUsersPseudoAfterASwitchAndIgnoresTheFirstUsersLoad() = runTest {
    val firstUserLoad = CompletableDeferred<Unit>()
    pseudos.pseudosByUser[FIRST_USER] = "First user's pseudo"
    pseudos.pseudosByUser[SECOND_USER] = "Second user's pseudo"
    pseudos.getGates[FIRST_USER] = firstUserLoad
    val editor = createEditor()
    advanceUntilIdle()
    assertEquals(listOf(FIRST_USER), pseudos.requestedUserIds)

    switchTo(editor, SECOND_USER)
    advanceUntilIdle()

    assertEquals(listOf(FIRST_USER), pseudos.cancelledUserIds)
    assertEquals("Second user's pseudo", editor.state.pseudo)
    assertFalse(editor.state.isLoading)

    firstUserLoad.complete(Unit)
    advanceUntilIdle()

    assertEquals("Second user's pseudo", editor.state.pseudo)
    assertEquals("Second user's pseudo", editor.state.savedPseudo)
  }

  @Test
  fun savesTheTrimmedPseudoAndKeepsTheSavedValueInState() = runTest {
    val editor = createEditor()
    advanceUntilIdle()

    editor.updatePseudo("  New pseudo  ")
    editor.save()
    advanceUntilIdle()

    assertEquals("New pseudo", pseudos.stored)
    assertEquals("New pseudo", editor.state.pseudo)
    assertEquals("New pseudo", editor.state.savedPseudo)
    assertNull(editor.state.error)
  }

  @Test
  fun reportsLoadAndSaveFailuresAndAllowsRetry() = runTest {
    pseudos.getFailure = IllegalStateException("offline")
    val editor = createEditor()
    advanceUntilIdle()

    assertEquals(PseudoEditError.LOAD_FAILED, editor.state.error)
    assertFalse(editor.state.isLoading)

    editor.updatePseudo("Blocked")
    editor.save()
    advanceUntilIdle()
    assertNotEquals("Blocked", pseudos.stored)

    pseudos.getFailure = null
    pseudos.stored = "Existing"
    editor.retryLoad()
    advanceUntilIdle()
    assertEquals("Existing", editor.state.pseudo)
    assertNull(editor.state.error)

    pseudos.setFailure = IllegalStateException("offline")
    editor.updatePseudo("New pseudo")
    editor.save()
    advanceUntilIdle()
    assertEquals(PseudoEditError.SAVE_FAILED, editor.state.error)
    assertFalse(editor.state.isSaving)

    pseudos.setFailure = null
    editor.save()
    advanceUntilIdle()
    assertEquals("New pseudo", editor.state.savedPseudo)
    assertNull(editor.state.error)
  }

  @Test
  fun aTakenPseudoShowsItsOwnErrorAndEditingClearsIt() = runTest {
    val editor = createEditor()
    advanceUntilIdle()
    pseudos.setFailure = AuthException(AuthError.PSEUDO_TAKEN)

    editor.updatePseudo("Taken")
    editor.save()
    advanceUntilIdle()

    assertEquals(PseudoEditError.PSEUDO_TAKEN, editor.state.error)
    assertEquals("Inge", editor.state.savedPseudo)
    assertFalse(editor.state.isSaving)

    editor.updatePseudo("Available")
    assertNull(editor.state.error)
  }

  @Test
  fun aSaveRejectedForAnotherReasonShowsTheGenericSaveError() = runTest {
    val editor = createEditor()
    advanceUntilIdle()
    pseudos.setFailure = AuthException(AuthError.NETWORK)

    editor.updatePseudo("New pseudo")
    editor.save()
    advanceUntilIdle()

    assertEquals(PseudoEditError.SAVE_FAILED, editor.state.error)
    assertEquals("Inge", editor.state.savedPseudo)
  }

  @Test
  fun capsTheEditedPseudoAtTheMaximumLength() = runTest {
    val editor = createEditor()
    advanceUntilIdle()

    editor.updatePseudo("a".repeat(MAX_PSEUDO_LENGTH + 5))
    editor.save()
    advanceUntilIdle()

    assertEquals("a".repeat(MAX_PSEUDO_LENGTH), editor.state.savedPseudo)
    assertEquals("a".repeat(MAX_PSEUDO_LENGTH), pseudos.stored)
  }

  @Test
  fun keepsAPseudoOfExactlyTheMaximumLengthWhole() = runTest {
    val editor = createEditor()
    advanceUntilIdle()

    editor.updatePseudo("a".repeat(MAX_PSEUDO_LENGTH))

    assertEquals("a".repeat(MAX_PSEUDO_LENGTH), editor.state.pseudo)
    assertTrue(editor.state.canSave)
  }

  @Test
  fun capsTheEditedPseudoAtTheMaximumNumberOfUnicodeCodePoints() = runTest {
    val editor = createEditor()
    advanceUntilIdle()
    val expected = "😀".repeat(MAX_PSEUDO_LENGTH)

    editor.updatePseudo("😀".repeat(MAX_PSEUDO_LENGTH + 5))
    editor.save()
    advanceUntilIdle()

    assertEquals(expected, editor.state.pseudo)
    assertEquals(expected, editor.state.savedPseudo)
    assertEquals(expected, pseudos.stored)
  }

  @Test
  fun doesNotSaveAPseudoLongerThanTheMaximumAfterTrimming() = runTest {
    val editor = createEditor()
    advanceUntilIdle()

    editor.updatePseudo("a".repeat(MAX_PSEUDO_LENGTH) + " ")
    editor.save()
    advanceUntilIdle()

    assertEquals("a".repeat(MAX_PSEUDO_LENGTH), pseudos.stored)
  }

  @Test
  fun cancellationDuringASaveIsNotReportedAsAFailure() = runTest {
    val editor = createEditor()
    advanceUntilIdle()
    pseudos.setFailure = CancellationException("cancelled")

    editor.updatePseudo("New pseudo")
    editor.save()
    advanceUntilIdle()

    assertNull(editor.state.error)
    assertFalse(editor.state.isSaving)
  }

  @Test
  fun cancellationDuringALoadDoesNotLeaveTheLoadingIndicatorActive() = runTest {
    pseudos.getFailure = CancellationException("cancelled")
    val editor = createEditor()
    advanceUntilIdle()

    assertFalse(editor.state.isLoading)
    assertNull(editor.state.error)
  }

  @Test
  fun doesNotSaveBlankOrUnchangedPseudo() = runTest {
    val editor = createEditor()
    advanceUntilIdle()

    editor.save()
    editor.updatePseudo("   ")
    editor.save()
    advanceUntilIdle()

    assertEquals(0, pseudos.saveCount)
  }

  @Test
  fun doesNotSaveAPseudoMadeOnlyOfInvisiblePadding() = runTest {
    val editor = createEditor()
    advanceUntilIdle()

    editor.updatePseudo("​")
    assertFalse(editor.state.canSave)
    editor.save()
    advanceUntilIdle()

    assertEquals(0, pseudos.saveCount)
    assertNull(editor.state.error)
  }

  @Test
  fun aPseudoCanOnlyBeSavedWhenItChangedAndNothingBlocksIt() {
    val changed = PseudoEditState(pseudo = "New", savedPseudo = "Old")

    assertTrue(changed.canSave)
    assertFalse(changed.copy(pseudo = "Old").canSave)
    assertFalse(changed.copy(isLoading = true).canSave)
    assertFalse(changed.copy(isSaving = true).canSave)
    assertFalse(changed.copy(error = PseudoEditError.LOAD_FAILED).canSave)
    assertTrue(changed.copy(error = PseudoEditError.SAVE_FAILED).canSave)
  }

  @Test
  fun retryingTheLoadIsIgnoredWithoutALoadFailureAndWithoutAUser() = runTest {
    val editor = createEditor()
    advanceUntilIdle()
    val requests = pseudos.requestedUserIds.size

    editor.retryLoad()
    advanceUntilIdle()
    assertEquals(requests, pseudos.requestedUserIds.size)

    val signedOut = createEditor(userId = null)
    signedOut.retryLoad()
    advanceUntilIdle()
    assertEquals(requests, pseudos.requestedUserIds.size)
  }

  @Test
  fun aSecondRetryWhileTheLoadRunsDoesNotStartAnotherRequest() = runTest {
    pseudos.getFailure = IllegalStateException("offline")
    val editor = createEditor()
    advanceUntilIdle()
    pseudos.getFailure = null
    val gate = CompletableDeferred<Unit>()
    pseudos.getGates[FIRST_USER] = gate
    val requests = pseudos.requestedUserIds.size

    editor.retryLoad()
    editor.retryLoad()
    advanceUntilIdle()
    assertEquals(requests + 1, pseudos.requestedUserIds.size)
    assertTrue(editor.state.isLoading)

    gate.complete(Unit)
    advanceUntilIdle()
    assertFalse(editor.state.isLoading)
  }

  @Test
  fun savingWithoutAUserDoesNothing() = runTest {
    val editor = createEditor(userId = null)

    editor.updatePseudo("New pseudo")
    editor.save()
    advanceUntilIdle()

    assertEquals(0, pseudos.saveCount)
    assertNull(editor.state.error)
  }

  @Test
  fun aSaveThatEndsAfterAnAccountSwitchDoesNotTouchTheNewUsersPseudo() = runTest {
    pseudos.pseudosByUser[SECOND_USER] = "Second"
    val editor = createEditor()
    advanceUntilIdle()
    val gate = CompletableDeferred<Unit>()
    pseudos.setGate = gate
    editor.updatePseudo("New pseudo")
    editor.save()
    advanceUntilIdle()
    assertTrue(editor.state.isSaving)

    switchTo(editor, SECOND_USER)
    advanceUntilIdle()
    gate.complete(Unit)
    advanceUntilIdle()

    assertEquals("Second", editor.state.pseudo)
    assertEquals("Second", editor.state.savedPseudo)
    assertNull(editor.state.error)
    assertFalse(editor.state.isSaving)
  }

  @Test
  fun aFailedSaveThatEndsAfterAnAccountSwitchDoesNotShowAnErrorToTheNewUser() = runTest {
    pseudos.pseudosByUser[SECOND_USER] = "Second"
    val editor = createEditor()
    advanceUntilIdle()
    val gate = CompletableDeferred<Unit>()
    pseudos.setGate = gate
    pseudos.setFailure = IllegalStateException("offline")
    editor.updatePseudo("New pseudo")
    editor.save()
    advanceUntilIdle()

    switchTo(editor, SECOND_USER)
    advanceUntilIdle()
    gate.complete(Unit)
    advanceUntilIdle()

    assertNull(editor.state.error)
  }

  private companion object {
    const val FIRST_USER = "user-1"
    const val SECOND_USER = "user-2"
  }
}
