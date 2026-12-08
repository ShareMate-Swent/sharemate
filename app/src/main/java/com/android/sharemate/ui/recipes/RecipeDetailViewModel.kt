// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.recipes.RecipeClock
import com.android.sharemate.model.recipes.RecipeDetail
import com.android.sharemate.model.recipes.RecipeDetailFailure
import com.android.sharemate.model.recipes.RecipeDetailRepository
import com.android.sharemate.model.recipes.RecipeDetailResult
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.SystemRecipeClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface RecipeDetailUiState {
  data object Loading : RecipeDetailUiState

  data object NotLoaded : RecipeDetailUiState

  data class Success(val recipe: RecipeDetail) : RecipeDetailUiState

  data class Error(val failure: RecipeFailure) : RecipeDetailUiState {
    constructor(reason: RecipeDetailFailure) : this(RecipeFailure(reason))

    val reason: RecipeDetailFailure
      get() = failure.reason
  }
}
/** Destination-owned live state only: ingredients/instructions never form an offline cache. */
class RecipeDetailViewModel(
    private val repository: RecipeDetailRepository,
    clock: RecipeClock = SystemRecipeClock,
    private val invalidatePreviews: suspend (RecipeFailureReason) -> Unit = {},
    invalidations: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
) : ViewModel() {
  private val mutableState = MutableStateFlow<RecipeDetailUiState>(RecipeDetailUiState.Loading)
  val uiState = mutableState.asStateFlow()
  private val gate = RecipeRetryGate(viewModelScope, clock)
  val retryRemainingMillis = gate.remainingMillis
  private var selectedId: String? = null
  private var request: Job? = null
  private var generation = 0
  private val connectivity = MutableStateFlow<Boolean?>(null)
  val online = connectivity.asStateFlow()
  private var accessLost = false
  private var recoveryFailure: RecipeFailure? = null

  init {
    viewModelScope.launch {
      invalidations.collect {
        accessLost = true
        generation++
        request?.cancel()
        request = null
        mutableState.value = RecipeDetailUiState.Error(RecipeFailureReason.ACCESS)
      }
    }
  }

  /**
   * Applies connectivity for this detail. False cancels the active request and blocks retry. True
   * or null (unknown) permits explicit retry subject to the retry gate. Never fetches.
   */
  fun connectivityChanged(connected: Boolean?) {
    if (online.value == connected) return
    connectivity.value = connected
    if (connected == false && !accessLost) {
      generation++
      request?.cancel()
      request = null
      mutableState.value = RecipeDetailUiState.Error(RecipeDetailFailure.OFFLINE)
    }
    if (connected != false &&
        (mutableState.value as? RecipeDetailUiState.Error)?.reason == RecipeDetailFailure.OFFLINE)
        mutableState.value =
            RecipeDetailUiState.Error(recoveryFailure ?: RecipeFailure(RecipeDetailFailure.NETWORK))
  }

  fun open(id: String) {
    if (selectedId == id &&
        (request?.isActive == true ||
            mutableState.value is RecipeDetailUiState.Success ||
            mutableState.value is RecipeDetailUiState.Error))
        return
    if (selectedId != id) {
      generation++
      request?.cancel()
      request = null
    }
    selectedId = id
    load(id)
  }

  fun retry() {
    if (online.value == false) return
    val state = mutableState.value
    if (state == RecipeDetailUiState.NotLoaded ||
        (state is RecipeDetailUiState.Error && gate.permits(state.failure)))
        selectedId?.let(::load)
  }

  fun leave() {
    generation++
    request?.cancel()
    request = null
    mutableState.value = RecipeDetailUiState.NotLoaded
  }

  private fun load(id: String) {
    if (accessLost || request?.isActive == true || retryRemainingMillis.value > 0) return
    if (online.value == false) {
      mutableState.value = RecipeDetailUiState.Error(RecipeDetailFailure.OFFLINE)
      return
    }
    val token = ++generation
    recoveryFailure = null
    gate.accept(null)
    mutableState.value = RecipeDetailUiState.Loading
    request =
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
          try {
            val result = repository.getDetails(id)
            ensureActive()
            if (generation != token) return@launch
            when (result) {
              is RecipeDetailResult.Success ->
                  mutableState.value =
                      if (result.recipe.id == id) RecipeDetailUiState.Success(result.recipe)
                      else RecipeDetailUiState.Error(RecipeDetailFailure.MALFORMED)
              is RecipeDetailResult.Failure -> {
                recoveryFailure = result.failure
                gate.accept(result.failure)
                // Render recovery before asynchronous disk invalidation can suspend.
                mutableState.value = RecipeDetailUiState.Error(result.failure)
                if (result.reason in
                    setOf(RecipeDetailFailure.AUTHENTICATION, RecipeDetailFailure.ACCESS)) {
                  accessLost = true
                  try {
                    invalidatePreviews(result.reason)
                  } catch (e: CancellationException) {
                    throw e
                  } catch (_: Exception) {}
                }
              }
            }
          } catch (e: CancellationException) {
            if (generation == token) mutableState.value = RecipeDetailUiState.NotLoaded
            throw e
          } catch (_: Exception) {
            ensureActive()
            if (generation == token)
                mutableState.value = RecipeDetailUiState.Error(RecipeDetailFailure.UNKNOWN)
          }
        }
  }
}
