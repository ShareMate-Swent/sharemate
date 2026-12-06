// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.recipes.RecipeDetail
import com.android.sharemate.model.recipes.RecipeDetailFailure
import com.android.sharemate.model.recipes.RecipeDetailRepository
import com.android.sharemate.model.recipes.RecipeDetailResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface RecipeDetailUiState {
  data object Loading : RecipeDetailUiState

  data class Success(val recipe: RecipeDetail) : RecipeDetailUiState

  data class Error(val reason: RecipeDetailFailure) : RecipeDetailUiState
}
/**
 * Destination-owned state; rotation retains success, leaving cancels pending work. No persistent
 * caching.
 */
class RecipeDetailViewModel(private val repository: RecipeDetailRepository) : ViewModel() {
  private val mutableState = MutableStateFlow<RecipeDetailUiState>(RecipeDetailUiState.Loading)
  val uiState = mutableState.asStateFlow()
  private var selectedId: String? = null
  private var request: Job? = null
  private var generation = 0

  /** Same recipe success/in-flight calls are idempotent; a new identity cancels its predecessor. */
  fun open(id: String) {
    if (selectedId == id &&
        (request?.isActive == true ||
            mutableState.value is RecipeDetailUiState.Success ||
            mutableState.value is RecipeDetailUiState.Error))
        return
    selectedId = id
    load(id)
  }

  fun retry() {
    val error = mutableState.value as? RecipeDetailUiState.Error ?: return
    if (error.reason.retryable) selectedId?.let(::load)
  }
  /** Called on actual destination departure, not on configuration recreation. */
  fun leave() {
    generation++
    request?.cancel()
    request = null
  }

  private fun load(id: String) {
    request?.cancel()
    val token = ++generation
    mutableState.value = RecipeDetailUiState.Loading
    request =
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
          try {
            val result = repository.getDetails(id)
            ensureActive()
            if (generation == token)
                mutableState.value =
                    when (result) {
                      is RecipeDetailResult.Success ->
                          if (result.recipe.id == id) RecipeDetailUiState.Success(result.recipe)
                          else RecipeDetailUiState.Error(RecipeDetailFailure.MALFORMED)
                      is RecipeDetailResult.Failure -> RecipeDetailUiState.Error(result.reason)
                    }
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            ensureActive()
            if (generation == token)
                mutableState.value = RecipeDetailUiState.Error(RecipeDetailFailure.SERVICE)
          }
        }
  }
}
