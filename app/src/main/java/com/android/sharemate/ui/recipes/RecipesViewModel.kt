// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.recipes.RecipeClock
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.RecipePreview
import com.android.sharemate.model.recipes.RecipePreviewSnapshot
import com.android.sharemate.model.recipes.RecipePreviewStore
import com.android.sharemate.model.recipes.RecipeRepository
import com.android.sharemate.model.recipes.RecipeRequestResult
import com.android.sharemate.model.recipes.RecipeSuggestion
import com.android.sharemate.model.recipes.SystemRecipeClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Requests, metadata-only offline previews and recovery belong to this authenticated graph. */
class RecipesViewModel(
    private val repository: RecipeRepository,
    private val previews: RecipePreviewStore,
    private val clock: RecipeClock = SystemRecipeClock,
    private val presentation: RecipePresentation = RecipePresentation(),
) : ViewModel() {
  private val mutableState = MutableStateFlow<RecipesUiState>(RecipesUiState.Idle)
  val uiState = mutableState.asStateFlow()
  private val gate = RecipeRetryGate(viewModelScope, clock)
  val retryRemainingMillis = gate.remainingMillis
  private var request: Job? = null
  private var save: Job? = null
  private var generation = 0
  private var online: Boolean? = null

  private data class Recovery(
      val preview: RecipePreviewSnapshot? = null,
      val accessLost: Boolean = false,
  )

  private var recovery = Recovery()
  private var recoveryFailure: RecipeFailure? = null

  /** Selected local sort option, independent of provider requests. */
  val selectedOption = presentation.selectedOption

  /** Changes the displayed order without fetching new suggestions. */
  fun selectOption(option: RecipePresentationOption?) {
    presentation.select(option)
    val displayed = mutableState.value.liveResult ?: return
    val sorted = presentation.present().copy(retrievedAtMillis = displayed.retrievedAtMillis)
    mutableState.value =
        when (val state = mutableState.value) {
          is RecipesUiState.Success -> sorted
          is RecipesUiState.Refreshing -> state.copy(previous = sorted)
          is RecipesUiState.Error -> state.copy(previous = sorted)
          else -> state
        }
  }

  init {
    viewModelScope.launch {
      previews.invalidations.collect { accessRevoked(RecipeFailureReason.ACCESS) }
    }
    viewModelScope.launch {
      val cached = cacheOperation { previews.read() } ?: return@launch
      if (!recovery.accessLost && recovery.preview == null) {
        recovery = recovery.copy(preview = cached)
        val state = mutableState.value
        if (state == RecipesUiState.Idle || state is RecipesUiState.Error && state.previous == null)
            mutableState.value =
                RecipesUiState.Previews(cached, online == false, state.recoveryError)
      }
    }
  }

  /** Network events never start provider requests; offline views contain exempted metadata only. */
  fun connectivityChanged(connected: Boolean?) {
    if (online == connected) return
    online = connected
    val state = mutableState.value
    if (connected == false && !recovery.accessLost) {
      generation++
      request?.cancel()
      request = null
      showFailure(RecipeFailure(RecipeFailureReason.OFFLINE), preserveGate = true)
    } else if (state is RecipesUiState.Previews) {
      val error =
          if (state.failure?.reason == RecipeFailureReason.OFFLINE) recoveryFailure
          else state.failure
      mutableState.value = state.copy(offline = connected == false, failure = error)
    } else if (connected == true && state.recoveryError?.reason == RecipeFailureReason.OFFLINE) {
      mutableState.value =
          RecipesUiState.Error(recoveryFailure ?: RecipeFailure(RecipeFailureReason.NETWORK))
    }
  }

  /** Repeats a recoverable request when the retry gate permits it. */
  fun retry() {
    val error = mutableState.value.recoveryError
    if (error == null || gate.permits(error)) requestRecipes()
  }

  /** Duplicate submissions are coalesced; navigation/rotation never calls this automatically. */
  fun requestRecipes() {
    if (request?.isActive == true || recovery.accessLost || retryRemainingMillis.value > 0) return
    if (online == false) return showFailure(RecipeFailure(RecipeFailureReason.OFFLINE))
    val token = ++generation
    recoveryFailure = null
    gate.accept(null)
    mutableState.value =
        mutableState.value.liveResult?.let(RecipesUiState::Refreshing) ?: RecipesUiState.Loading
    request =
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
          try {
            val result = repository.suggestRecipes()
            ensureActive()
            if (generation != token) return@launch
            when (result) {
              is RecipeRequestResult.Success -> showSuccess(result.recipes)
              RecipeRequestResult.EmptyInventory ->
                  mutableState.value = RecipesUiState.EmptyInventory
              is RecipeRequestResult.Failure -> showFailure(result.failure)
              RecipeRequestResult.Offline -> showFailure(RecipeFailure(RecipeFailureReason.OFFLINE))
              RecipeRequestResult.ServiceError ->
                  showFailure(RecipeFailure(RecipeFailureReason.SERVICE))
            }
          } catch (cancelled: CancellationException) {
            if (generation == token)
                mutableState.value = mutableState.value.liveResult ?: RecipesUiState.Idle
            throw cancelled
          } catch (_: Exception) {
            // Defensive boundary for a faulty repository; cancellation still takes
            // precedence.
            ensureActive()
            if (generation == token) showFailure(RecipeFailure(RecipeFailureReason.UNKNOWN))
          }
        }
  }

  /** Cancels the active request and drops content tied to the revoked identity. */
  fun accessRevoked(reason: RecipeFailureReason) {
    generation++
    request?.cancel()
    request = null
    showFailure(RecipeFailure(reason))
  }

  private fun showSuccess(recipes: List<RecipeSuggestion>) {
    val time = clock.wallTimeMillis()
    val success =
        RecipesUiState.Success(
            fullMatchesFirst(recipes).map {
              RecipeCardData(
                  it.id,
                  it.title,
                  it.imageUrl,
                  it.matchingIngredientCount,
                  it.missingIngredientCount,
                  it.missingIngredients,
                  it.usesExpiringIngredients)
            },
            time)
    presentation.accept(success)
    val displayed = presentation.present().copy(retrievedAtMillis = time)
    val snapshot =
        RecipePreviewSnapshot(recipes.map { RecipePreview(it.id, it.title, it.imageUrl) }, time)
    recovery = Recovery(preview = snapshot)
    mutableState.value = displayed
    save?.cancel()
    save = viewModelScope.launch { cacheOperation { previews.write(snapshot) } }
  }

  private fun showFailure(error: RecipeFailure, preserveGate: Boolean = false) {
    if (error.reason != RecipeFailureReason.OFFLINE) recoveryFailure = error
    if (!preserveGate) gate.accept(error)
    if (error.reason in setOf(RecipeFailureReason.AUTHENTICATION, RecipeFailureReason.ACCESS)) {
      recovery = Recovery(accessLost = true)
      save?.cancel()
      viewModelScope.launch { cacheOperation { previews.clear() } }
    }
    val previous =
        mutableState.value.liveResult.takeUnless { recovery.accessLost || online == false }
    val preview = recovery.preview
    mutableState.value =
        if (previous == null && preview != null)
            RecipesUiState.Previews(preview, online == false, error)
        else RecipesUiState.Error(error, previous)
  }

  private suspend fun <T> cacheOperation(operation: suspend () -> T): T? =
      try {
        operation()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        null
      }
}
