// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** ViewModel-owned presentation state; never requests data and never mutates the default order. */
class RecipePresentation {
  private val mutableSelectedOption = MutableStateFlow<RecipePresentationOption?>(null)
  /** Current local sort choice; null means the retained response order. Not persisted. */
  val selectedOption = mutableSelectedOption.asStateFlow()
  private var defaultRecipes: List<RecipeCardData> = emptyList()

  /** Changes local presentation only. StateFlow suppresses duplicate selection emissions. */
  fun select(option: RecipePresentationOption?) {
    mutableSelectedOption.value = option
  }

  /** Captures the mapped default before applying the retained selection to a fresh response. */
  fun accept(state: RecipesUiState): RecipesUiState {
    if (state !is RecipesUiState.Success) return state
    defaultRecipes = state.recipes
    return present()
  }

  /** Restores the exact default when no option is selected, including stable ties. */
  fun present(): RecipesUiState.Success =
      RecipesUiState.Success(selectedOption.value?.apply(defaultRecipes) ?: defaultRecipes)
}
