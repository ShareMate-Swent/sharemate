// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.recipes.*
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*

/** Favourite toggling, the Favorites view and the limit in both recipe ViewModels. */
@OptIn(ExperimentalCoroutinesApi::class)
class RecipeFavoritesViewModelTest : RecipeClock {
  private val dispatcher = StandardTestDispatcher()
  private val store = ViewModelStore()
  private var requests = 0
  private val soup =
      RecipeSuggestion(
          "12",
          "Soup",
          null,
          1,
          2,
          missingIngredients = listOf("Salt", "Leek"),
          usedIngredients = listOf(UsedRecipeIngredient("Rice")))
  private val stew = RecipeSuggestion("13", "Stew", null, 1, 0)

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After
  fun tearDown() {
    store.clear()
    Dispatchers.resetMain()
  }

  override fun wallTimeMillis() = 1234L

  override fun elapsedTimeMillis() = dispatcher.scheduler.currentTime

  private fun stored(count: Int, first: Int = 100) =
      List(count) { FavoriteRecipe("${first + it}", "Recipe ${first + it}", emptyList()) }

  private fun list(favorites: RecipeFavoritesRepository) =
      RecipesViewModel(
              RecipeRepository {
                requests++
                RecipeRequestResult.Success(listOf(soup, stew))
              },
              RecipeListRecovery(NoRecipePreviewStore),
              this,
              RecipePresentation(),
              favorites)
          .also { store.put("list${store.keys().size}", it) }

  private fun detail(
      favorites: RecipeFavoritesRepository,
      repository: RecipeDetailRepository = RecipeDetailRepository {
        RecipeDetailResult.Success(detailFixture(it))
      },
  ) = RecipeDetailViewModel(repository, favorites = favorites).also { store.put("detail", it) }

  private fun TestScope.loaded(favorites: RecipeFavoritesRepository) =
      list(favorites).also {
        it.requestRecipes()
        runCurrent()
      }

  @Test
  fun starFromLiveCardStoresUsedThenMissingNamesAndSecondTapRemovesIt() = runTest {
    val fake = FakeRecipeFavorites()
    val vm = loaded(fake)
    vm.setFavorite("12", true)
    runCurrent()
    assertEquals(listOf(FavoriteRecipe("12", "Soup", listOf("Rice", "Salt", "Leek"))), fake.current)
    assertEquals(setOf("12"), vm.favoritesState.value.ids)
    vm.setFavorite("13", true)
    runCurrent()
    assertEquals(listOf("13", "12"), vm.favoritesState.value.items.map { it.id })
    vm.setFavorite("12", false)
    runCurrent()
    assertEquals(listOf("12"), fake.removeCalls)
    assertEquals(setOf("13"), vm.favoritesState.value.ids)
  }

  @Test
  fun idsOutsideTheLiveResultAreNeverAdded() = runTest {
    val fake = FakeRecipeFavorites()
    val idle = list(fake)
    idle.setFavorite("12", true)
    runCurrent()
    val vm = loaded(fake)
    vm.setFavorite("99", true)
    runCurrent()
    assertTrue(fake.addCalls.isEmpty())
    assertTrue(vm.favoritesState.value.items.isEmpty())
  }

  @Test
  fun favoritesChipNeverRequestsAndDeselectingRestoresTheSuggestionState() = runTest {
    val vm = list(FakeRecipeFavorites())
    vm.showFavorites(true)
    runCurrent()
    assertEquals(RecipesUiState.Idle, vm.uiState.value)
    assertEquals(0, requests)
    vm.showFavorites(false)
    vm.requestRecipes()
    runCurrent()
    val option = RecipePresentationOption.entries.first()
    vm.selectOption(option)
    val before = vm.uiState.value
    vm.showFavorites(true)
    runCurrent()
    assertTrue(vm.favoritesState.value.showing)
    vm.showFavorites(false)
    runCurrent()
    assertFalse(vm.favoritesState.value.showing)
    assertSame(before, vm.uiState.value)
    assertEquals(option, vm.selectedOption.value)
    assertEquals(1, requests)
  }

  @Test
  fun limitIsReachedOnlyByARefusedAddAtFiftyAndAnyRemovalClearsIt() = runTest {
    for ((count, refused) in listOf(48 to false, 49 to false, 50 to true)) {
      val fake = FakeRecipeFavorites(stored(count))
      val vm = loaded(fake)
      vm.setFavorite("12", true)
      runCurrent()
      assertEquals("count $count", refused, vm.favoritesState.value.limitReached)
      assertEquals("count $count", !refused, "12" in vm.favoritesState.value.ids)
      assertEquals(minOf(count + 1, MAX_RECIPE_FAVORITES), fake.current.size)
    }
    val fake = FakeRecipeFavorites(stored(MAX_RECIPE_FAVORITES))
    val vm = loaded(fake)
    val other = list(fake)
    vm.setFavorite("12", true)
    runCurrent()
    assertTrue(vm.favoritesState.value.limitReached)
    other.setFavorite("100", false)
    runCurrent()
    assertFalse(vm.favoritesState.value.limitReached)
    vm.setFavorite("12", true)
    runCurrent()
    assertTrue("12" in other.favoritesState.value.ids)
    assertFalse(vm.favoritesState.value.limitReached)
  }

  @Test
  fun writeFailureBelowTheLimitChangesNothingAndShowsNoLimitMessage() = runTest {
    val fake = FakeRecipeFavorites(stored(10)).apply { failWrites = true }
    val vm = loaded(fake)
    vm.setFavorite("12", true)
    vm.setFavorite("100", false)
    runCurrent()
    assertEquals(stored(10), vm.favoritesState.value.items)
    assertFalse(vm.favoritesState.value.limitReached)
  }

  @Test
  fun aFailedWriteFollowedByAnotherScreenFillingTheListShowsNoLimitMessage() = runTest {
    val fake = FakeRecipeFavorites(stored(MAX_RECIPE_FAVORITES - 1)).apply { failWrites = true }
    val vm = loaded(fake)
    val other = loaded(fake)
    vm.setFavorite("12", true)
    runCurrent()
    fake.failWrites = false
    other.setFavorite("13", true)
    runCurrent()
    assertEquals(MAX_RECIPE_FAVORITES, fake.current.size)
    assertFalse(vm.favoritesState.value.limitReached)
  }

  @Test
  fun unreadableFavoritesBecomeAnEmptyListWithoutCrashing() = runTest {
    val broken =
        object : RecipeFavoritesRepository {
          override val favorites: Flow<List<FavoriteRecipe>> = flow { throw IOException("disk") }

          override suspend fun add(recipe: FavoriteRecipe) = false

          override suspend fun remove(recipeId: String) = Unit
        }
    val vm = loaded(broken)
    vm.setFavorite("12", true)
    runCurrent()
    assertEquals(RecipeFavoritesUiState(), vm.favoritesState.value)
    val detail = detail(broken)
    detail.open("12")
    detail.setFavorite(true)
    runCurrent()
    assertTrue(detail.favoriteIds.value.isEmpty())
    assertTrue(detail.uiState.value is RecipeDetailUiState.Success)
  }

  @Test
  fun quickDoubleTapOnAnEmptyStarEndsStarredWithoutDuplicate() = runTest {
    val fake = FakeRecipeFavorites()
    val vm = loaded(fake)
    vm.setFavorite("12", true)
    vm.setFavorite("12", true)
    runCurrent()
    assertEquals(listOf("12"), fake.current.map { it.id })
    assertEquals(setOf("12"), vm.favoritesState.value.ids)
  }

  /**
   * Stephan's case: another screen removed the favourite just before this star redrew, so the user
   * taps a star that is still filled. The tap asks to unstar, which never adds the recipe back.
   */
  @Test
  fun tappingAStaleFilledStarAfterAnotherScreenRemovedItNeverAddsItBack() = runTest {
    val fake = FakeRecipeFavorites(listOf(FavoriteRecipe("12", "Soup", listOf("Rice"))))
    val vm = loaded(fake)
    assertEquals(setOf("12"), vm.favoritesState.value.ids)
    fake.remove("12")
    vm.setFavorite("12", false)
    runCurrent()
    assertTrue(fake.addCalls.isEmpty())
    assertTrue(fake.current.isEmpty())
    assertTrue(vm.favoritesState.value.ids.isEmpty())
  }

  @Test
  fun tappingAStaleEmptyStarAfterAnotherScreenAddedItKeepsOneFavorite() = runTest {
    val fake = FakeRecipeFavorites()
    val vm = loaded(fake)
    loaded(fake).setFavorite("12", true)
    vm.setFavorite("12", true)
    runCurrent()
    assertEquals(listOf("12"), fake.current.map { it.id })
    assertTrue(fake.removeCalls.isEmpty())
  }

  /**
   * Hubasa's case: Back right after a detail star clears the detail ViewModel while the store is
   * still writing. With the app's [OutlivingRecipeFavorites] the star and the unstar are still
   * saved.
   */
  @Test
  fun aDetailStarIsStillSavedWhenTheUserLeavesBeforeTheWriteEnds() = runTest {
    val fake = FakeRecipeFavorites()
    val slow =
        object : RecipeFavoritesRepository by fake {
          override suspend fun add(recipe: FavoriteRecipe): Boolean {
            delay(SLOW_WRITE_MILLIS)
            return fake.add(recipe)
          }

          override suspend fun remove(recipeId: String) {
            delay(SLOW_WRITE_MILLIS)
            fake.remove(recipeId)
          }
        }
    val app = CoroutineScope(SupervisorJob() + dispatcher)
    for ((favorite, expected) in listOf(true to listOf("12"), false to emptyList())) {
      val vm = detail(OutlivingRecipeFavorites(slow, app))
      vm.open("12")
      runCurrent()
      vm.setFavorite(favorite)
      runCurrent()
      store.clear()
      advanceUntilIdle()
      assertEquals("favorite $favorite", expected, fake.current.map { it.id })
    }
    app.cancel()
  }

  @Test
  fun detailStarWorksOnlyOnceLoaded() = runTest {
    val pending = CompletableDeferred<RecipeDetailResult>()
    val states =
        listOf<Pair<String, RecipeDetailRepository>>(
            "loading" to RecipeDetailRepository { pending.await() },
            "error" to
                RecipeDetailRepository { RecipeDetailResult.Failure(RecipeDetailFailure.NETWORK) },
            "not loaded" to RecipeDetailRepository { pending.await() })
    for ((name, repository) in states) {
      val fake = FakeRecipeFavorites()
      val vm = detail(fake, repository)
      vm.open("12")
      if (name == "not loaded") vm.leave()
      runCurrent()
      vm.setFavorite(true)
      runCurrent()
      assertTrue(name, fake.addCalls.isEmpty() && fake.removeCalls.isEmpty())
    }
  }

  @Test
  fun detailStarStoresIdTitleAndAtMostThirtyNamesAndUpdatesTheList() = runTest {
    val names = List(MAX_FAVORITE_INGREDIENTS + 1) { "Item $it" }
    val recipe =
        detailFixture("12")
            .copy(
                title = "Big soup",
                ingredients = names.map { RecipeDetailIngredient(it, null, null, null) })
    val fake = FakeRecipeFavorites()
    val suggestions = list(fake)
    val vm = detail(fake) { RecipeDetailResult.Success(recipe) }
    vm.open("12")
    vm.setFavorite(true)
    runCurrent()
    val expected = FavoriteRecipe("12", "Big soup", names.take(MAX_FAVORITE_INGREDIENTS))
    assertEquals(listOf(expected), fake.addCalls)
    assertEquals(listOf(expected), suggestions.favoritesState.value.items)
    assertEquals(setOf("12"), vm.favoriteIds.value)
    suggestions.setFavorite("12", false)
    runCurrent()
    assertTrue(vm.favoriteIds.value.isEmpty())
  }

  @Test
  fun detailRefusedAtTheLimitReportsItAndRemovalClearsIt() = runTest {
    val fake = FakeRecipeFavorites(stored(MAX_RECIPE_FAVORITES))
    val vm = detail(fake)
    vm.open("12")
    vm.setFavorite(true)
    runCurrent()
    assertTrue(vm.favoriteLimitReached.value)
    assertFalse("12" in vm.favoriteIds.value)
    fake.remove("100")
    runCurrent()
    assertFalse(vm.favoriteLimitReached.value)
  }

  @Test
  fun accessAndAuthenticationFailuresNeverClearFavorites() = runTest {
    for (reason in listOf(RecipeDetailFailure.ACCESS, RecipeDetailFailure.AUTHENTICATION)) {
      val fake = FakeRecipeFavorites(stored(2))
      val vm = detail(fake) { RecipeDetailResult.Failure(reason) }
      vm.open("12")
      runCurrent()
      assertTrue(vm.uiState.value is RecipeDetailUiState.Error)
      assertEquals(stored(2), fake.current)
      assertEquals(setOf("100", "101"), vm.favoriteIds.value)
      assertTrue(fake.removeCalls.isEmpty())
    }
  }

  private companion object {
    const val SLOW_WRITE_MILLIS = 1_000L
  }
}
