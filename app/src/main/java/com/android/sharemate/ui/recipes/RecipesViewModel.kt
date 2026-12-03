// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.recipes.RecipeRepository
import com.android.sharemate.model.recipes.RecipeRequestResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Shared by the fridge action and Recipes destination; only explicit actions start requests. */
class RecipesViewModel(
    private val repository: RecipeRepository,
    private val presentation: RecipePresentation,
) : ViewModel() {
  private val mutableState = MutableStateFlow<RecipesUiState>(RecipesUiState.Idle)
  val uiState = mutableState.asStateFlow()
  private var request: Job? = null
  /** Presentation choice retained with this graph-scoped ViewModel across configuration changes. */
  val selectedOption = presentation.selectedOption

  /** Changes local presentation only; null restores the untouched default presentation order. */
  fun selectOption(option: RecipePresentationOption?) {
    presentation.select(option)
    if (mutableState.value is RecipesUiState.Success) mutableState.value = presentation.present()
  }

  private fun responseState(result: RecipeRequestResult): RecipesUiState =
      when (result) {
        is RecipeRequestResult.Success ->
            RecipesUiState.Success(
                fullMatchesFirst(result.recipes).map {
                  RecipeCardData(
                      it.id,
                      it.title,
                      it.imageUrl,
                      it.matchingIngredientCount,
                      it.missingIngredientCount,
                      it.missingIngredients,
                      it.usesExpiresSoonIngredients,
                  )
                })
        RecipeRequestResult.Offline -> RecipesUiState.Error(RecipesErrorReason.OFFLINE)
        RecipeRequestResult.ServiceError -> RecipesUiState.Error(RecipesErrorReason.SERVICE)
      }

  /** A new press replaces an older request; an obsolete response cannot overwrite its result. */
  fun requestRecipes() {
    request?.cancel()
    mutableState.value = RecipesUiState.Loading
    request =
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
          try {
            val result = repository.suggestRecipes()
            ensureActive()
            mutableState.value = presentation.accept(responseState(result))
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            // Defensive boundary for a faulty repository; cancellation still takes
            // precedence.
            ensureActive()
            mutableState.value = RecipesUiState.Error(RecipesErrorReason.SERVICE)
          }
        }
  }
}
