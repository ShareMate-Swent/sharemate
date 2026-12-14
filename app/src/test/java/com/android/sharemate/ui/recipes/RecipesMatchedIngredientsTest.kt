// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.recipes.NoRecipePreviewStore
import com.android.sharemate.model.recipes.RecipeClock
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.RecipeRequestResult
import com.android.sharemate.model.recipes.RecipeSuggestion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipesMatchedIngredientsTest : RecipeClock {
  private val dispatcher = StandardTestDispatcher()
  private val store = ViewModelStore()
  private val soup =
      RecipeSuggestion("soup", "Soup", null, 2, 0, matchedIngredientNames = listOf("leek", "milk"))
  private val pie = RecipeSuggestion("pie", "Pie", null, 1, 1)
  private val results = ArrayDeque<RecipeRequestResult>()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After
  fun tearDown() {
    store.clear()
    Dispatchers.resetMain()
  }

  override fun wallTimeMillis() = 1234L

  override fun elapsedTimeMillis() = dispatcher.scheduler.currentTime

  private fun model() =
      RecipesViewModel({ results.removeFirst() }, RecipeListRecovery(NoRecipePreviewStore), this)
          .also { store.put("recipes", it) }

  @Test
  fun liveSuggestionGivesItsMatchedNames() = runTest {
    results += RecipeRequestResult.Success(listOf(soup, pie))
    val vm = model()
    assertTrue(vm.matchedIngredients("soup").first().isEmpty())

    vm.requestRecipes()
    advanceUntilIdle()

    assertEquals(setOf("leek", "milk"), vm.matchedIngredients("soup").first())
    assertTrue(vm.matchedIngredients("pie").first().isEmpty())
    assertTrue(vm.matchedIngredients("cake").first().isEmpty())
    assertEquals(
        listOf("leek", "milk"),
        (vm.uiState.value as RecipesUiState.Success)
            .recipes
            .single { it.id == "soup" }
            .matchedIngredientNames)
  }

  @Test
  fun failedRefreshKeepsTheShownSuggestionMatches() = runTest {
    results += RecipeRequestResult.Success(listOf(soup))
    results += RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.NETWORK))
    val vm = model()
    vm.requestRecipes()
    advanceUntilIdle()

    vm.requestRecipes()
    advanceUntilIdle()

    assertTrue(vm.uiState.value is RecipesUiState.Error)
    assertEquals(setOf("leek", "milk"), vm.matchedIngredients("soup").first())
  }

  @Test
  fun noLiveResultGivesNoMatches() = runTest {
    results += RecipeRequestResult.EmptyInventory
    val vm = model()

    vm.requestRecipes()
    advanceUntilIdle()

    assertTrue(vm.matchedIngredients("soup").first().isEmpty())
  }
}
