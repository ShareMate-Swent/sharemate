// Co-authored-by: Copilot <223556219+Copilot@users.noreply.github.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex
// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.household

import androidx.lifecycle.SavedStateHandle
import com.android.sharemate.model.auth.AuthRepository
import com.android.sharemate.model.auth.AuthSession
import com.android.sharemate.model.household.FridgeType
import com.android.sharemate.model.household.Household
import com.android.sharemate.model.household.HouseholdEntryGuard
import com.android.sharemate.model.household.HouseholdRepository
import com.android.sharemate.model.household.InMemoryHouseholdRepository
import com.android.sharemate.model.text.TextLimits
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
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
class CreateHouseholdViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private lateinit var repository: RecordingRepository
  private lateinit var auth: FakeAuthRepository
  private val onlineGuard = HouseholdEntryGuard(isOnline = { true })

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
    repository = RecordingRepository()
    auth = FakeAuthRepository(AuthSession("user-1", "user@example.com"))
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  @Test
  fun successTrimsNameAndShowsInviteCode() = runTest {
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    viewModel.updateName("  Shared kitchen  ")
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(listOf("Shared kitchen"), repository.createdNames)
    assertEquals(listOf(FridgeType.SHARED), repository.createdTypes)
    assertEquals("ABC123", viewModel.state.value.inviteCode)
    assertFalse(viewModel.state.value.isLoading)
  }

  @Test
  fun blankNameDoesNotCallRepository() = runTest {
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    viewModel.updateName("   ")
    viewModel.createHousehold()
    advanceUntilIdle()
    assertTrue(repository.createdNames.isEmpty())
  }

  @Test
  fun failureCanBeRetried() = runTest {
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    viewModel.updateType(FridgeType.PRIVATE)
    repository.failure = IllegalStateException("unavailable")
    viewModel.updateName("Kitchen")
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(CreateHouseholdError.CREATION_FAILED, viewModel.state.value.error)
    assertEquals(FridgeType.PRIVATE, viewModel.state.value.type)
    repository.failure = null
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals("", viewModel.state.value.inviteCode)
    assertEquals(2, repository.createCalls.get())
    assertEquals(listOf(FridgeType.PRIVATE, FridgeType.PRIVATE), repository.createdTypes)
  }

  @Test
  fun cancellationIsNotReportedAsCreationFailure() = runTest {
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    repository.failure = CancellationException("cancelled")
    viewModel.updateName("Kitchen")
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(1, repository.createCalls.get())
    assertNull(viewModel.state.value.error)
    assertNull(viewModel.state.value.inviteCode)
    assertFalse(viewModel.state.value.isLoading)
  }

  @Test
  fun noSessionDoesNotCallRepository() = runTest {
    auth.sessionState.value = null
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    viewModel.updateName("Kitchen")
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(CreateHouseholdError.NO_SESSION, viewModel.state.value.error)
    assertTrue(repository.createdNames.isEmpty())
  }

  @Test
  fun loadingPreventsDoubleSubmission() = runTest {
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    repository.gate = CompletableDeferred()
    viewModel.updateName("Kitchen")
    viewModel.updateType(FridgeType.PRIVATE)
    viewModel.createHousehold()
    // Change before the coroutine runs as well as while the repository is suspended.
    viewModel.updateType(FridgeType.SHARED)
    advanceUntilIdle()
    viewModel.updateType(FridgeType.SHARED)
    viewModel.createHousehold()
    assertTrue(viewModel.state.value.isLoading)
    assertEquals(1, repository.createCalls.get())
    assertEquals(listOf(FridgeType.PRIVATE), repository.createdTypes)
    assertEquals(FridgeType.PRIVATE, viewModel.state.value.type)
    repository.gate!!.complete(Unit)
    advanceUntilIdle()
    assertFalse(viewModel.state.value.isLoading)
  }

  @Test
  fun choiceCanChangeBeforeCreationButIsFrozenAfterSuccess() = runTest {
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    assertEquals(FridgeType.SHARED, viewModel.state.value.type)
    viewModel.updateType(FridgeType.PRIVATE)
    viewModel.updateType(FridgeType.SHARED)
    viewModel.updateType(FridgeType.PRIVATE)
    viewModel.updateName("My fridge")
    viewModel.createHousehold()
    advanceUntilIdle()

    viewModel.updateType(FridgeType.SHARED)
    viewModel.createHousehold()
    advanceUntilIdle()

    assertEquals(FridgeType.PRIVATE, viewModel.state.value.type)
    assertEquals(listOf(FridgeType.PRIVATE), repository.createdTypes)
    assertEquals(1, repository.createCalls.get())
  }

  @Test
  fun recreationRetriesOriginalRequestAndNewEntryUsesNewOperation() = runTest {
    for (type in FridgeType.entries) {
      for (failure in listOf(IllegalStateException("failed"), CancellationException("cancelled"))) {
        repository = RecordingRepository()
        repository.failure = failure
        val saved = SavedStateHandle()
        val original = CreateHouseholdViewModel(repository, auth, onlineGuard, saved)
        original.updateName(" Kitchen ")
        original.updateType(type)
        original.createHousehold()
        advanceUntilIdle()
        original.updateName("Changed")
        original.updateType(
            if (type == FridgeType.PRIVATE) FridgeType.SHARED else FridgeType.PRIVATE)
        assertEquals("Kitchen", original.state.value.name)
        assertEquals(type, original.state.value.type)

        val restored = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
        val recreated = CreateHouseholdViewModel(repository, auth, onlineGuard, restored)
        assertTrue(recreated.state.value.hasCreationOperation)
        repository.failure = null
        recreated.createHousehold()
        advanceUntilIdle()
        assertEquals(listOf("Kitchen", "Kitchen"), repository.createdNames)
        assertEquals(listOf(type, type), repository.createdTypes)
        assertEquals(1, repository.operationIds.distinct().size)
        val confirmed =
            CreateHouseholdViewModel(
                repository,
                auth,
                onlineGuard,
                SavedStateHandle(restored.keys().associateWith { restored.get<Any?>(it) }))
        confirmed.createHousehold()
        advanceUntilIdle()
        assertEquals(2, repository.createCalls.get())
        val newEntry = CreateHouseholdViewModel(repository, auth, onlineGuard)
        newEntry.updateName("Kitchen")
        newEntry.createHousehold()
        advanceUntilIdle()
        assertEquals(2, repository.operationIds.distinct().size)
      }
    }
  }

  @Test
  fun restoredOperationCannotBeSubmittedAsAnotherUser() = runTest {
    repository.failure = IllegalStateException("unavailable")
    val saved = SavedStateHandle()
    val original = CreateHouseholdViewModel(repository, auth, onlineGuard, saved)
    original.updateName("Kitchen")
    original.createHousehold()
    advanceUntilIdle()
    auth.sessionState.value = AuthSession("other", "other@example.com")
    val recreated = CreateHouseholdViewModel(repository, auth, onlineGuard, saved)
    recreated.createHousehold()
    advanceUntilIdle()
    assertEquals(1, repository.createCalls.get())
    assertEquals(CreateHouseholdError.CREATION_FAILED, recreated.state.value.error)
  }

  @Test
  fun offlineBeforeTheCallSendsNothingAndReleasesTheLock() = runTest {
    var online = false
    val saved = SavedStateHandle()
    val viewModel =
        CreateHouseholdViewModel(repository, auth, HouseholdEntryGuard({ online }), saved)
    viewModel.updateName("Kitchen")
    viewModel.createHousehold()
    advanceUntilIdle()

    assertEquals(CreateHouseholdError.OFFLINE, viewModel.state.value.error)
    assertEquals(0, repository.createCalls.get())
    assertFalse(viewModel.state.value.hasCreationOperation)
    assertFalse(viewModel.state.value.isLoading)
    assertFalse(saved.contains("creation_operation"))
    viewModel.updateName("Pantry")
    assertEquals("Pantry", viewModel.state.value.name)

    online = true
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(listOf("Pantry"), repository.createdNames)
    assertEquals("ABC123", viewModel.state.value.inviteCode)
  }

  @Test
  fun offlineAfterAnUnknownOutcomeKeepsTheLockAndTheOperation() = runTest {
    var online = true
    val viewModel = CreateHouseholdViewModel(repository, auth, HouseholdEntryGuard({ online }))
    repository.failure = IllegalStateException("lost")
    viewModel.updateName("Kitchen")
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(CreateHouseholdError.CREATION_FAILED, viewModel.state.value.error)

    online = false
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(CreateHouseholdError.OFFLINE, viewModel.state.value.error)
    assertTrue(viewModel.state.value.hasCreationOperation)
    viewModel.updateName("Other")
    assertEquals("Kitchen", viewModel.state.value.name)

    online = true
    repository.failure = null
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(1, repository.operationIds.distinct().size)
    assertEquals(2, repository.createCalls.get())
  }

  @Test
  fun aLateCreationFailsKeepsTheLockAndTheRetryReusesTheOperation() = runTest {
    val viewModel =
        CreateHouseholdViewModel(
            repository, auth, HouseholdEntryGuard({ true }, timeoutMillis = 1_000L))
    repository.gate = CompletableDeferred()
    viewModel.updateName("Kitchen")
    viewModel.createHousehold()
    advanceUntilIdle()

    assertEquals(CreateHouseholdError.CREATION_FAILED, viewModel.state.value.error)
    assertTrue(viewModel.state.value.hasCreationOperation)
    assertFalse(viewModel.state.value.isLoading)

    repository.gate = null
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(1, repository.operationIds.distinct().size)
    assertEquals("ABC123", viewModel.state.value.inviteCode)
  }

  @Test
  fun aTimeoutOrOfflineFailureOfTheGuardNeverLeavesTheScreenLoading() = runTest {
    for (online in listOf(true, false)) {
      val viewModel =
          CreateHouseholdViewModel(
              repository, auth, HouseholdEntryGuard({ online }, timeoutMillis = 10L))
      repository.gate = CompletableDeferred()
      viewModel.updateName("Kitchen")
      viewModel.createHousehold()
      advanceUntilIdle()
      assertFalse(viewModel.state.value.isLoading)
      assertNull(viewModel.state.value.inviteCode)
    }
  }

  private class FakeAuthRepository(session: AuthSession?) : AuthRepository {
    val sessionState = MutableStateFlow(session)
    override val session: Flow<AuthSession?> = sessionState

    override suspend fun signIn(email: String, password: String) = Unit

    override suspend fun signUp(email: String, password: String, displayName: String) = Unit

    override suspend fun signInWithGoogle(idToken: String) =
        error("Google sign-in is not used by this fake")

    override fun signOut() {
      sessionState.value = null
    }
  }

  private class RecordingRepository : HouseholdRepository {
    private val delegate = InMemoryHouseholdRepository()
    val createdNames = mutableListOf<String>()
    val createdTypes = mutableListOf<FridgeType>()
    val operationIds = mutableListOf<String>()
    val createCalls = AtomicInteger()
    var failure: Exception? = null
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun createHousehold(
        name: String,
        creatorId: String,
        type: FridgeType,
        operationId: String
    ): Household {
      createCalls.incrementAndGet()
      createdNames += name
      createdTypes += type
      operationIds += operationId
      gate?.await()
      failure?.let { throw it }
      return Household(
          inviteCode = if (type == FridgeType.SHARED) "ABC123" else "",
          name = name,
          createdBy = creatorId,
          type = type)
    }

    override suspend fun joinHousehold(inviteCode: String, userId: String) =
        delegate.joinHousehold(inviteCode, userId)

    override suspend fun leaveHousehold(userId: String) = delegate.leaveHousehold(userId)

    override suspend fun getHousehold(householdId: String) = delegate.getHousehold(householdId)

    override suspend fun getHouseholdForUser(userId: String) = delegate.getHouseholdForUser(userId)
  }

  @Test
  fun pastedNameIsCutToTheLimitAndCreatedWithIt() = runTest {
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    viewModel.updateName("n".repeat(TextLimits.HOUSEHOLD_NAME * 10))
    assertEquals("n".repeat(TextLimits.HOUSEHOLD_NAME), viewModel.state.value.name)
    viewModel.createHousehold()
    advanceUntilIdle()
    assertEquals(listOf("n".repeat(TextLimits.HOUSEHOLD_NAME)), repository.createdNames)
  }

  @Test
  fun nameAtTheLimitIsKeptAndOneMoreCodePointIsDropped() = runTest {
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard)
    for (unit in listOf("a", "😀")) {
      viewModel.updateName(unit.repeat(TextLimits.HOUSEHOLD_NAME))
      assertEquals(unit.repeat(TextLimits.HOUSEHOLD_NAME), viewModel.state.value.name)
      viewModel.updateName(unit.repeat(TextLimits.HOUSEHOLD_NAME + 1))
      assertEquals(unit.repeat(TextLimits.HOUSEHOLD_NAME), viewModel.state.value.name)
    }
  }

  @Test
  fun cutNameIsSavedForRestoration() = runTest {
    val saved = SavedStateHandle()
    val viewModel = CreateHouseholdViewModel(repository, auth, onlineGuard, saved)

    viewModel.updateName("n".repeat(TextLimits.HOUSEHOLD_NAME + 5))

    assertEquals(
        "n".repeat(TextLimits.HOUSEHOLD_NAME),
        CreateHouseholdViewModel(repository, auth, onlineGuard, saved).state.value.name)
  }
}
