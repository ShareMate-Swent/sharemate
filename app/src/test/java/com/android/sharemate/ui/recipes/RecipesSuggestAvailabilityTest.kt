// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.recipes.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * [RecipesViewModel.canRequestRecipes] is true exactly when a Suggest Recipes tap would request.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RecipesSuggestAvailabilityTest {
  private val dispatcher = StandardTestDispatcher()
  private val owners = ViewModelStore()
  private val clock =
      object : RecipeClock {
        override fun wallTimeMillis() = 100000L + dispatcher.scheduler.currentTime

        override fun elapsedTimeMillis() = dispatcher.scheduler.currentTime
      }
  private val recipe = RecipeSuggestion("12", "Rice", null, 2, 1)
  private val results = ArrayDeque<CompletableDeferred<RecipeRequestResult>>()
  private var calls = 0
  private val repository = RecipeRepository {
    calls++
    CompletableDeferred<RecipeRequestResult>().also { results.addLast(it) }.await()
  }

  private fun model(store: RecipePreviewStore = NoRecipePreviewStore) =
      RecipesViewModel(repository, store, clock).also { owners.put("suggestions", it) }

  private fun TestScope.answer(result: RecipeRequestResult) {
    results.removeFirst().complete(result)
    runCurrent()
  }

  private fun failure(reason: RecipeFailureReason, retryAfterMillis: Long? = null) =
      RecipeRequestResult.Failure(RecipeFailure(reason, retryAfterMillis))

  @Before fun setup() = Dispatchers.setMain(dispatcher)

  @After
  fun cleanup() {
    owners.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun lockedOnlyWhileARequestRunsAndOpenAgainAfterEachAnswer() =
      runTest(dispatcher) {
        val vm = model()
        runCurrent()
        assertTrue(vm.canRequestRecipes.value)
        vm.requestRecipes()
        runCurrent()
        assertTrue(vm.uiState.value is RecipesUiState.Loading)
        assertFalse(vm.canRequestRecipes.value)
        answer(RecipeRequestResult.Success(listOf(recipe)))
        assertTrue(vm.canRequestRecipes.value)
        vm.requestRecipes()
        runCurrent()
        assertTrue(vm.uiState.value is RecipesUiState.Refreshing)
        assertFalse(vm.canRequestRecipes.value)
        answer(failure(RecipeFailureReason.SERVICE))
        assertTrue(vm.canRequestRecipes.value)
        vm.requestRecipes()
        runCurrent()
        answer(RecipeRequestResult.EmptyInventory)
        assertTrue(vm.canRequestRecipes.value)
        assertEquals(3, calls)
      }

  @Test
  fun authenticationAndAccessFailuresLockTheButtonBecauseRequestsAreIgnored() =
      runTest(dispatcher) {
        for (reason in listOf(RecipeFailureReason.AUTHENTICATION, RecipeFailureReason.ACCESS)) {
          calls = 0
          val vm = model()
          vm.requestRecipes()
          runCurrent()
          answer(failure(reason))
          assertEquals(reason, vm.uiState.value.recoveryError?.reason)
          assertFalse("$reason", vm.canRequestRecipes.value)
          vm.requestRecipes()
          runCurrent()
          assertEquals("$reason ignores the tap", 1, calls)
          assertFalse(vm.canRequestRecipes.value)
          owners.clear()
        }
      }

  @Test
  fun identityInvalidationLocksTheButton() =
      runTest(dispatcher) {
        val revoked = MutableSharedFlow<Unit>()
        val store =
            object : RecipePreviewStore {
              override val invalidations = revoked

              override suspend fun read(): RecipePreviewSnapshot? = null

              override suspend fun write(snapshot: RecipePreviewSnapshot) = Unit

              override suspend fun clear() = Unit
            }
        val vm = model(store)
        runCurrent()
        assertTrue(vm.canRequestRecipes.value)
        revoked.emit(Unit)
        runCurrent()
        assertFalse(vm.canRequestRecipes.value)
      }

  @Test
  fun retryCooldownLocksTheButtonUntilItEnds() =
      runTest(dispatcher) {
        val vm = model()
        vm.requestRecipes()
        runCurrent()
        answer(failure(RecipeFailureReason.COOLDOWN, retryAfterMillis = 2_000))
        assertFalse(vm.canRequestRecipes.value)
        advanceTimeBy(1_999)
        runCurrent()
        assertFalse(vm.canRequestRecipes.value)
        vm.requestRecipes()
        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(vm.canRequestRecipes.value)
        vm.requestRecipes()
        runCurrent()
        assertEquals(2, calls)
      }

  @Test
  fun savedPreviewsCanAskForCurrentSuggestions() =
      runTest(dispatcher) {
        val cached = RecipePreviewSnapshot(listOf(RecipePreview("12", "Rice", null)), 1000L)
        val store =
            object : RecipePreviewStore {
              override suspend fun read() = cached

              override suspend fun write(snapshot: RecipePreviewSnapshot) = Unit

              override suspend fun clear() = Unit
            }
        val vm = model(store)
        runCurrent()
        assertTrue(vm.uiState.value is RecipesUiState.Previews)
        assertTrue(vm.canRequestRecipes.value)
        vm.requestRecipes()
        runCurrent()
        assertEquals(1, calls)
      }
}
