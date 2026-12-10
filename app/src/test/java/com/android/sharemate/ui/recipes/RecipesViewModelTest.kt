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
class RecipesViewModelTest : RecipeClock {
  private val dispatcher = StandardTestDispatcher()
  private val store = ViewModelStore()
  private val soup = RecipeSuggestion("soup", "Soup", null, 2, 1)

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After
  fun tearDown() {
    store.clear()
    Dispatchers.resetMain()
  }

  override fun wallTimeMillis() = 1234L

  override fun elapsedTimeMillis() = dispatcher.scheduler.currentTime

  private fun model(
      repository: RecipeRepository,
      previews: RecipePreviewStore = NoRecipePreviewStore,
      logFailure: (String) -> Unit = {},
  ) =
      RecipesViewModel(
              repository, RecipeListRecovery(previews, logFailure), this, RecipePresentation())
          .also { store.put("recipes", it) }

  @Test
  fun bestMatchShareFirstWithStableTies() = runTest {
    fun recipe(id: String, missing: Int, matching: Int = 2) =
        RecipeSuggestion(id, id, null, matching, missing, List(missing) { "Ingredient $it" })
    val input =
        listOf(
            recipe("many-first", 3),
            recipe("one-first", 1),
            recipe("full-first", 0),
            recipe("two", 2),
            recipe("one-second", 1),
            recipe("full-second", 0),
            recipe("many-second", 3),
            recipe("big-partial", 3, matching = 8))
    val originalOrder = input.map { it.id }
    val vm = model(FakeRecipeRepository(RecipeRequestResult.Success(input), delayMillis = 0))
    vm.requestRecipes()
    val actual = (vm.uiState.value as RecipesUiState.Success).recipes
    assertEquals(
        listOf(
            "full-first",
            "full-second",
            "big-partial",
            "one-first",
            "one-second",
            "two",
            "many-first",
            "many-second"),
        actual.map { it.id })
    assertEquals(originalOrder, input.map { it.id })
    actual.forEach { result ->
      assertEquals(
          input.single { it.id == result.id }.missingIngredients, result.missingIngredients)
    }
  }

  @Test
  fun emptyAndSingleRecipeListsKeepTheirMeaning() = runTest {
    for (count in listOf(0, 1, 4)) {
      val recipe = RecipeSuggestion("single", "Soup", null, 1, count)
      val vm =
          model(FakeRecipeRepository(RecipeRequestResult.Success(listOf(recipe)), delayMillis = 0))
      vm.requestRecipes()
      val actual = (vm.uiState.value as RecipesUiState.Success).recipes
      assertEquals(listOf("single"), actual.map { it.id })
      assertEquals(count, actual.single().missingIngredientCount)
    }
    val empty = model(FakeRecipeRepository(delayMillis = 0))
    empty.requestRecipes()
    assertEquals(RecipesUiState.Success(emptyList(), 1234L), empty.uiState.value)
  }

  @Test
  fun noRequestUntilExplicitActionAndLoadingUntilCompletion() = runTest {
    var calls = 0
    val pending = CompletableDeferred<RecipeRequestResult>()
    val vm =
        model(
            RecipeRepository {
              calls++
              pending.await()
            })
    runCurrent()
    assertEquals(RecipesUiState.Idle, vm.uiState.value)
    assertEquals(0, calls)
    vm.requestRecipes()
    assertEquals(1, calls)
    assertEquals(RecipesUiState.Loading, vm.uiState.value)
    pending.complete(RecipeRequestResult.Success(listOf(soup)))
    runCurrent()
    assertEquals(
        RecipesUiState.Success(listOf(RecipeCardData("soup", "Soup", null, 2, 1)), 1234L),
        vm.uiState.value)
  }

  @Test
  fun emptyResponseIsSuccessfulAndDoesNotRetryItself() = runTest {
    var calls = 0
    val vm =
        model(
            RecipeRepository {
              calls++
              RecipeRequestResult.Success(emptyList())
            })
    vm.requestRecipes()
    advanceUntilIdle()
    assertEquals(RecipesUiState.Success(emptyList(), 1234L), vm.uiState.value)
    assertEquals(1, calls)
  }

  @Test
  fun errorsRemainTypedAndExplicitRetryCanRecover() = runTest {
    var response: RecipeRequestResult = RecipeRequestResult.Offline
    var calls = 0
    val vm =
        model(
            RecipeRepository {
              calls++
              response
            })
    vm.requestRecipes()
    assertEquals(RecipesUiState.Error(RecipesErrorReason.OFFLINE), vm.uiState.value)
    response = RecipeRequestResult.ServiceError
    vm.requestRecipes()
    assertEquals(RecipesUiState.Error(RecipesErrorReason.SERVICE), vm.uiState.value)
    response = RecipeRequestResult.Success(listOf(soup))
    vm.requestRecipes()
    assertTrue(vm.uiState.value is RecipesUiState.Success)
    assertEquals(3, calls)
  }

  @Test
  fun unexpectedRepositoryFailureIsNotThrownToTheScreen() = runTest {
    val vm = model(RecipeRepository { throw IllegalStateException("Broken repository") })
    vm.requestRecipes()
    assertEquals(RecipesUiState.Error(RecipesErrorReason.UNKNOWN), vm.uiState.value)
  }

  @Test
  fun clearingOwnerCancelsRequestWithoutDisplayingServiceFailure() = runTest {
    var cancelled = false
    val vm =
        model(
            RecipeRepository {
              try {
                awaitCancellation()
              } finally {
                cancelled = true
              }
            })
    vm.requestRecipes()
    store.clear()
    runCurrent()
    assertTrue(cancelled)
    assertEquals(RecipesUiState.Idle, vm.uiState.value)
  }

  @Test
  fun repositoryCancellationIsNotConvertedIntoAnError() = runTest {
    val vm = model(RecipeRepository { throw CancellationException("Cancelled") })
    vm.requestRecipes()
    runCurrent()
    assertEquals(RecipesUiState.Idle, vm.uiState.value)
  }

  @Test
  fun duplicatePressCoalescesAndCancelledObsoleteNonCooperativeResponseCannotWin() = runTest {
    var calls = 0
    val oldResponse = CompletableDeferred<RecipeRequestResult>()
    val latestResponse = CompletableDeferred<RecipeRequestResult>()
    val vm =
        model(
            RecipeRepository {
              calls++
              if (calls == 1) withContext(NonCancellable) { oldResponse.await() }
              else latestResponse.await()
            })
    vm.requestRecipes()
    vm.requestRecipes()
    assertEquals(1, calls)
    vm.connectivityChanged(false)
    vm.connectivityChanged(true)
    vm.requestRecipes()
    assertEquals(2, calls)
    latestResponse.complete(RecipeRequestResult.Success(listOf(soup)))
    runCurrent()
    val latest = vm.uiState.value
    oldResponse.complete(RecipeRequestResult.ServiceError)
    runCurrent()
    assertEquals(latest, vm.uiState.value)
    assertTrue(latest is RecipesUiState.Success)
  }

  @Test
  fun recoveryRetainsExpirySortingMissingNamesAndRetrievalTime() = runTest {
    val milk =
        soup.copy(id = "milk", missingIngredients = listOf("Milk"), usesExpiringIngredients = true)
    val input = listOf(soup.copy(missingIngredients = listOf("Salt")), milk)
    val pending = CompletableDeferred<RecipeRequestResult>()
    var calls = 0
    val vm = model({ if (++calls == 1) RecipeRequestResult.Success(input) else pending.await() })
    vm.selectOption(RecipePresentationOption.EXPIRING_FIRST)
    vm.requestRecipes()
    val loaded = vm.uiState.value as RecipesUiState.Success
    assertEquals(listOf("milk", "soup"), loaded.recipes.map { it.id })
    assertEquals(listOf("Milk"), loaded.recipes.first().missingIngredients)
    assertEquals(1234L, loaded.retrievedAtMillis)
    vm.requestRecipes()
    vm.selectOption(null)
    val refreshing = (vm.uiState.value as RecipesUiState.Refreshing).previous
    assertEquals(listOf("soup", "milk"), refreshing.recipes.map { it.id })
    assertEquals(loaded.retrievedAtMillis, refreshing.retrievedAtMillis)
    pending.complete(RecipeRequestResult.ServiceError)
    runCurrent()
    vm.selectOption(RecipePresentationOption.EXPIRING_FIRST)
    val failed = vm.uiState.value as RecipesUiState.Error
    assertEquals(loaded, failed.previous)
    assertEquals(2, calls)
  }

  @Test
  fun savedPreviewsWaitForExplicitOnlineRetry() = runTest {
    var calls = 0
    val cache =
        object : RecipePreviewStore by NoRecipePreviewStore {
          override suspend fun read() = RecipePreviewSnapshot(emptyList(), 123)

          override suspend fun write(snapshot: RecipePreviewSnapshot): Unit =
              throw CancellationException()
        }
    val vm = model({ RecipeRequestResult.Success(listOf(soup)).also { calls++ } }, cache)
    vm.connectivityChanged(false)
    runCurrent()
    assertTrue(vm.uiState.value is RecipesUiState.Previews)
    vm.retry()
    vm.connectivityChanged(true)
    assertEquals(0, calls)
    assertFalse((vm.uiState.value as RecipesUiState.Previews).offline)
    vm.retry()
    runCurrent()
    assertTrue(vm.uiState.value is RecipesUiState.Success)
    assertEquals(1, calls)
  }

  @Test
  fun cacheReadWriteAndClearFailuresStayLocalEvenOnInvalidation() = runTest {
    val revoked = kotlinx.coroutines.flow.MutableSharedFlow<Unit>()
    var calls = 0
    var clears = 0
    val logged = mutableListOf<String>()
    val cache =
        object : RecipePreviewStore by NoRecipePreviewStore {
          override val invalidations = revoked

          override suspend fun read(): RecipePreviewSnapshot? = error("cache read")

          override suspend fun write(snapshot: RecipePreviewSnapshot): Unit = error("disk write")

          override suspend fun clear(): Unit =
              if (clears++ == 0) error("disk clear") else throw CancellationException()
        }
    val vm =
        model({ RecipeRequestResult.Success(listOf(soup)).also { calls++ } }, cache, logged::add)
    vm.connectivityChanged(false)
    runCurrent()
    vm.connectivityChanged(true)
    assertEquals(RecipesUiState.Error(RecipeFailureReason.NETWORK), vm.uiState.value)
    vm.retry()
    runCurrent()
    assertTrue(vm.uiState.value is RecipesUiState.Success)
    vm.connectivityChanged(false)
    assertTrue(vm.uiState.value is RecipesUiState.Previews)
    revoked.emit(Unit)
    runCurrent()
    vm.accessRevoked(RecipeFailureReason.ACCESS)
    runCurrent()
    vm.connectivityChanged(true)
    vm.requestRecipes()
    assertEquals(1, calls)
    assertEquals(2, clears)
    assertEquals(listOf("read", "write", "clear"), logged)
    assertEquals(RecipesUiState.Error(RecipeFailureReason.ACCESS), vm.uiState.value)
  }

  @Test
  fun cooldownBlocksBothActionsAndExpiryDoesNotFetch() = runTest {
    var calls = 0
    val quota = RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.COOLDOWN, 2_000))
    val vm = model({ quota.also { calls++ } })
    vm.requestRecipes()
    vm.retry()
    vm.requestRecipes()
    assertEquals(1, calls)
    assertEquals(2_000L, vm.retryRemainingMillis.value)
    advanceTimeBy(2_000)
    runCurrent()
    assertEquals(0L, vm.retryRemainingMillis.value)
    assertEquals(1, calls)
    vm.retry()
    assertEquals(2, calls)
  }

  @Test
  fun emptyInventoryHasItsOwnStateAndKeepsTheLastPreview() = runTest {
    var result: RecipeRequestResult = RecipeRequestResult.Success(listOf(soup))
    val vm = model({ result })
    vm.requestRecipes()
    result = RecipeRequestResult.EmptyInventory
    vm.requestRecipes()
    assertEquals(RecipesUiState.EmptyInventory, vm.uiState.value)
    vm.connectivityChanged(false)
    assertEquals(
        listOf(soup.id),
        (vm.uiState.value as RecipesUiState.Previews).snapshot.recipes.map { it.id })
  }
}
