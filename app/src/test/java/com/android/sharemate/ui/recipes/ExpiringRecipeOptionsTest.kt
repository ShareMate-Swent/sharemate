// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModelStore
import com.android.sharemate.model.recipes.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpiringRecipeOptionsTest {
  private val dispatcher = StandardTestDispatcher()
  private val store = ViewModelStore()

  @Before fun setUp() = Dispatchers.setMain(dispatcher)

  @After
  fun tearDown() {
    store.clear()
    Dispatchers.resetMain()
  }

  @Test
  fun stablePriorityPreservesFullMatchOrderInBothGroupsAndClearRestoresIt() = runTest {
    var calls = 0
    fun recipe(id: String, title: String, missing: Int, soon: Boolean) =
        RecipeSuggestion(id, title, null, 1, missing, usesExpiringIngredients = soon)
    val input =
        listOf(
            recipe("soon-two", "Banana", 2, true),
            recipe("normal-full", "Apple", 0, false),
            recipe("soon-full-first", "Pear", 0, true),
            recipe("normal-one", "Orange", 1, false),
            recipe("soon-full-second", "Kiwi", 0, true),
            recipe("normal-two", "Mango", 2, false),
        )
    val vm =
        RecipesViewModel(
            RecipeRepository {
              calls++
              RecipeRequestResult.Success(input)
            },
            previews = NoRecipePreviewStore,
            presentation = RecipePresentation(),
        )
    store.put("recipes", vm)
    fun ids() = (vm.uiState.value as RecipesUiState.Success).recipes.map { it.id }
    vm.requestRecipes()
    val default =
        listOf(
            "normal-full",
            "soon-full-first",
            "soon-full-second",
            "normal-one",
            "soon-two",
            "normal-two",
        )
    assertEquals(default, ids())
    vm.selectOption(RecipePresentationOption.EXPIRING_FIRST)
    assertEquals(
        listOf(
            "soon-full-first",
            "soon-full-second",
            "soon-two",
            "normal-full",
            "normal-one",
            "normal-two",
        ),
        ids(),
    )
    vm.selectOption(RecipePresentationOption.TITLE_ASCENDING)
    assertEquals(
        listOf(
            "normal-full",
            "soon-two",
            "soon-full-second",
            "normal-two",
            "normal-one",
            "soon-full-first",
        ),
        ids(),
    )
    vm.selectOption(RecipePresentationOption.TITLE_DESCENDING)
    assertEquals(
        listOf(
            "soon-full-first",
            "normal-one",
            "normal-two",
            "soon-full-second",
            "soon-two",
            "normal-full",
        ),
        ids(),
    )
    vm.selectOption(null)
    assertEquals(default, ids())
    assertEquals(1, calls)
  }

  @Test
  fun noOrAllSoonRecipesKeepTheirDefaultOrder() = runTest {
    for (soon in listOf(false, true)) {
      val vm =
          RecipesViewModel(
              FakeRecipeRepository(
                  RecipeRequestResult.Success(
                      listOf(
                          RecipeSuggestion(
                              "second", "B", null, 1, 2, usesExpiringIngredients = soon),
                          RecipeSuggestion(
                              "first", "A", null, 1, 0, usesExpiringIngredients = soon),
                      )),
                  0,
              ),
              previews = NoRecipePreviewStore,
              presentation = RecipePresentation(),
          )
      store.put("recipes", vm)
      vm.requestRecipes()
      val before = vm.uiState.value
      vm.selectOption(RecipePresentationOption.EXPIRING_FIRST)
      assertEquals(before, vm.uiState.value)
    }
  }
}
