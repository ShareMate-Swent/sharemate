// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.recipes.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeRecoveryViewModelTest {
  private val dispatcher = StandardTestDispatcher()
  private val owners = ViewModelStore()
  private val clock =
      object : RecipeClock {
        override fun wallTimeMillis() = 100000L + dispatcher.scheduler.currentTime

        override fun elapsedTimeMillis() = dispatcher.scheduler.currentTime
      }
  private val recipe = RecipeSuggestion("12", "Rice", null, 2, 1)
  private val cached = RecipePreviewSnapshot(listOf(RecipePreview("12", "Rice", null)), 1000L)

  private class Store(var snapshot: RecipePreviewSnapshot? = null) : RecipePreviewStore {
    var writes = 0
    var clears = 0
    var failWrite = false

    override suspend fun read() = snapshot

    override suspend fun write(snapshot: RecipePreviewSnapshot) {
      if (failWrite) error("disk unavailable")
      writes++
      this.snapshot = snapshot
    }

    override suspend fun clear() {
      clears++
      snapshot = null
    }
  }

  private fun model(repo: RecipeRepository, store: RecipePreviewStore = NoRecipePreviewStore) =
      RecipesViewModel(repo, store, clock).also { owners.put("suggestions", it) }

  @Before fun setup() = Dispatchers.setMain(dispatcher)

  @After
  fun cleanup() {
    owners.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun duplicateRequestsCoalesceAndFailedRefreshPreservesContentAndCacheTime() =
      runTest(dispatcher) {
        val store = Store()
        var calls = 0
        val request = CompletableDeferred<RecipeRequestResult>()
        var result: RecipeRequestResult = RecipeRequestResult.Success(listOf(recipe))
        val vm =
            model(
                RecipeRepository {
                  calls++
                  if (calls == 1) request.await() else result
                },
                store)
        vm.requestRecipes()
        vm.requestRecipes()
        assertEquals(1, calls)
        request.complete(result)
        runCurrent()
        val success = vm.uiState.value as RecipesUiState.Success
        assertEquals(100000L, success.retrievedAtMillis)
        assertEquals(1, store.writes)
        result = RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.SERVICE))
        vm.requestRecipes()
        runCurrent()
        assertEquals(success, (vm.uiState.value as RecipesUiState.Error).previous)
        assertEquals(1, store.writes)
        assertEquals(100000L, store.snapshot!!.retrievedAtMillis)
        result = RecipeRequestResult.Success(emptyList())
        vm.retry()
        runCurrent()
        assertTrue((vm.uiState.value as RecipesUiState.Success).recipes.isEmpty())
        assertTrue(store.snapshot!!.recipes.isEmpty())
        assertEquals(2, store.writes)
      }

  @Test
  fun offlineStartupAcceptsLatePreviewReadAndReconnectNeverRequestsAutomatically() =
      runTest(dispatcher) {
        val pending = CompletableDeferred<RecipePreviewSnapshot?>()
        var calls = 0
        val store =
            object : RecipePreviewStore {
              override suspend fun read() = pending.await()

              override suspend fun write(snapshot: RecipePreviewSnapshot) = Unit

              override suspend fun clear() = Unit
            }
        val vm =
            model(
                RecipeRepository {
                  calls++
                  RecipeRequestResult.Success(listOf(recipe))
                },
                store)
        vm.connectivityChanged(false)
        runCurrent()
        pending.complete(cached)
        runCurrent()
        val offline = vm.uiState.value as RecipesUiState.Previews
        assertTrue(offline.offline)
        assertEquals(1000L, offline.snapshot.retrievedAtMillis)
        assertEquals(0, calls)
        vm.connectivityChanged(true)
        runCurrent()
        assertFalse((vm.uiState.value as RecipesUiState.Previews).offline)
        assertNull((vm.uiState.value as RecipesUiState.Previews).failure)
        assertEquals(0, calls)
        vm.retry()
        runCurrent()
        assertEquals(1, calls)
        assertTrue(vm.uiState.value is RecipesUiState.Success)
      }

  @Test
  fun offlineTransitionDiscardsRichDataButKeepsOnlyExemptPreviews() =
      runTest(dispatcher) {
        var calls = 0
        val store = Store()
        val vm =
            model(
                RecipeRepository {
                  calls++
                  RecipeRequestResult.Success(listOf(recipe))
                },
                store)
        vm.requestRecipes()
        runCurrent()
        vm.connectivityChanged(false)
        val state = vm.uiState.value as RecipesUiState.Previews
        assertEquals(listOf(RecipePreview("12", "Rice", null)), state.snapshot.recipes)
        vm.retry()
        assertEquals(1, calls)
        vm.connectivityChanged(true)
        assertEquals(1, calls)
      }

  @Test
  fun monotonicCooldownEnablesExplicitRetryWithoutAutomaticCallsOrDuplicateSubmission() =
      runTest(dispatcher) {
        var calls = 0
        var result: RecipeRequestResult =
            RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.COOLDOWN, 30000))
        val vm =
            model(
                RecipeRepository {
                  calls++
                  result
                })
        vm.requestRecipes()
        vm.retry()
        vm.requestRecipes()
        assertEquals(1, calls)
        advanceTimeBy(29999)
        runCurrent()
        vm.retry()
        assertEquals(1, calls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(0L, vm.retryRemainingMillis.value)
        assertEquals(1, calls)
        result = RecipeRequestResult.Success(listOf(recipe))
        vm.retry()
        assertEquals(2, calls)
      }

  @Test
  fun unknownProviderLimitHasNoRetryAndKnownDailyResetIsExplicit() =
      runTest(dispatcher) {
        var calls = 0
        var result: RecipeRequestResult =
            RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.PROVIDER_QUOTA))
        val vm =
            model(
                RecipeRepository {
                  calls++
                  result
                })
        vm.requestRecipes()
        vm.retry()
        assertEquals(1, calls)
        result =
            RecipeRequestResult.Failure(
                RecipeFailure(RecipeFailureReason.DAILY_QUOTA, 1000, 123456))
        vm.requestRecipes()
        vm.retry()
        assertEquals(2, calls)
        advanceTimeBy(1000)
        runCurrent()
        assertEquals(2, calls)
        vm.retry()
        assertEquals(3, calls)
      }

  @Test
  fun accessLossClearsMemoryAndPersistentPreviewsAndBlocksNewCallsInThatContext() =
      runTest(dispatcher) {
        val store = Store(cached)
        var calls = 0
        val vm =
            model(
                RecipeRepository {
                  calls++
                  RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.ACCESS))
                },
                store)
        runCurrent()
        assertTrue(vm.uiState.value is RecipesUiState.Previews)
        vm.requestRecipes()
        runCurrent()
        assertNull((vm.uiState.value as RecipesUiState.Error).previous)
        assertNull(store.snapshot)
        assertEquals(1, store.clears)
        vm.retry()
        vm.requestRecipes()
        vm.connectivityChanged(false)
        assertEquals(1, calls)
      }

  @Test
  fun cacheFailureDoesNotDiscardLiveSuccessAndEmptyInventoryDoesNotReplaceHistory() =
      runTest(dispatcher) {
        val store = Store(cached).apply { failWrite = true }
        var result: RecipeRequestResult = RecipeRequestResult.Success(listOf(recipe))
        val vm = model(RecipeRepository { result }, store)
        runCurrent()
        vm.requestRecipes()
        runCurrent()
        assertTrue(vm.uiState.value is RecipesUiState.Success)
        assertEquals(cached, store.snapshot)
        result = RecipeRequestResult.EmptyInventory
        vm.requestRecipes()
        runCurrent()
        assertEquals(RecipesUiState.EmptyInventory, vm.uiState.value)
        assertEquals(cached, store.snapshot)
      }

  @Test
  fun detailOfflineAndQuotaRecoveryNeverRequestSuggestionsOrRestoreInstructionsOffline() =
      runTest(dispatcher) {
        var details = 0
        var response: RecipeDetailResult =
            RecipeDetailResult.Failure(RecipeFailure(RecipeFailureReason.COOLDOWN, 2000))
        val vm =
            RecipeDetailViewModel(
                    RecipeDetailRepository {
                      details++
                      response
                    },
                    clock)
                .also { owners.put("detail", it) }
        vm.open("12")
        vm.retry()
        assertEquals(1, details)
        advanceTimeBy(2000)
        runCurrent()
        assertEquals(1, details)
        response = RecipeDetailResult.Success(detailFixture())
        vm.retry()
        assertTrue(vm.uiState.value is RecipeDetailUiState.Success)
        vm.connectivityChanged(false)
        vm.retry()
        assertEquals(RecipeDetailUiState.Success(detailFixture()), vm.uiState.value)
        assertEquals(2, details)
        vm.connectivityChanged(true)
        vm.retry()
        assertEquals(2, details)
        vm.leave()
        vm.connectivityChanged(false)
        vm.open("12")
        assertEquals(RecipeDetailUiState.Error(RecipeDetailFailure.OFFLINE), vm.uiState.value)
        vm.connectivityChanged(true)
        vm.retry()
        assertEquals(3, details)
      }

  @Test
  fun identityInvalidationDropsLoadedListAndDetailsAndCancelsFurtherRequests() =
      runTest(dispatcher) {
        val invalidations = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
        val store =
            object : RecipePreviewStore {
              override val invalidations = invalidations

              override suspend fun read(): RecipePreviewSnapshot? = null

              override suspend fun write(snapshot: RecipePreviewSnapshot) = Unit

              override suspend fun clear() = Unit
            }
        var suggestions = 0
        var details = 0
        val list =
            model(
                RecipeRepository {
                  suggestions++
                  RecipeRequestResult.Success(listOf(recipe))
                },
                store)
        val detail =
            RecipeDetailViewModel(
                    RecipeDetailRepository {
                      details++
                      RecipeDetailResult.Success(detailFixture())
                    },
                    clock,
                    invalidations = invalidations)
                .also { owners.put("detail", it) }
        runCurrent()
        list.requestRecipes()
        detail.open("12")
        assertTrue(list.uiState.value is RecipesUiState.Success)
        assertTrue(detail.uiState.value is RecipeDetailUiState.Success)
        invalidations.emit(Unit)
        runCurrent()
        assertEquals(
            RecipeFailureReason.ACCESS, (list.uiState.value as RecipesUiState.Error).reason)
        assertEquals(
            RecipeFailureReason.ACCESS, (detail.uiState.value as RecipeDetailUiState.Error).reason)
        list.retry()
        list.requestRecipes()
        detail.retry()
        assertEquals(1, suggestions)
        assertEquals(1, details)
      }

  @Test
  fun offlineReconnectionPreservesKnownQuotaOrUnknownProviderLimitWithoutReopeningRequests() =
      runTest(dispatcher) {
        for (failure in
            listOf(
                RecipeFailure(RecipeFailureReason.DAILY_QUOTA, 30000, 123456),
                RecipeFailure(RecipeFailureReason.PROVIDER_QUOTA))) {
          var calls = 0
          val vm =
              model(
                  RecipeRepository {
                    calls++
                    RecipeRequestResult.Failure(failure)
                  },
                  Store(cached))
          runCurrent()
          vm.requestRecipes()
          vm.connectivityChanged(false)
          assertTrue((vm.uiState.value as RecipesUiState.Previews).offline)
          vm.connectivityChanged(true)
          assertEquals(failure, (vm.uiState.value as RecipesUiState.Previews).failure)
          vm.retry()
          assertEquals(1, calls)
        }
      }

  @Test
  fun detailQuotaDoesNotBecomeTransientRetryAfterGoingOfflineAndBack() =
      runTest(dispatcher) {
        for (failure in
            listOf(
                RecipeFailure(RecipeFailureReason.DAILY_QUOTA, 30000, 123456),
                RecipeFailure(RecipeFailureReason.PROVIDER_QUOTA))) {
          var calls = 0
          val vm =
              RecipeDetailViewModel(
                      RecipeDetailRepository {
                        calls++
                        RecipeDetailResult.Failure(failure)
                      },
                      clock)
                  .also { owners.put("detail", it) }
          vm.open("12")
          vm.connectivityChanged(false)
          vm.connectivityChanged(true)
          assertEquals(failure, (vm.uiState.value as RecipeDetailUiState.Error).failure)
          vm.retry()
          assertEquals(1, calls)
        }
      }
}
