// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.recipes.NoRecipePreviewStore
import com.android.sharemate.model.recipes.RecipeClock
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.RecipePreview
import com.android.sharemate.model.recipes.RecipePreviewSnapshot
import com.android.sharemate.model.recipes.RecipePreviewStore
import com.android.sharemate.model.recipes.RecipeRepository
import com.android.sharemate.model.recipes.RecipeRequestResult
import com.android.sharemate.model.recipes.SystemRecipeClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Requests, metadata-only offline previews and recovery belong to this authenticated graph. */
class RecipesViewModel(
    private val repository: RecipeRepository,
    private val previews: RecipePreviewStore = NoRecipePreviewStore,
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
  private var previous: RecipesUiState.Success? = null
  private var preview: RecipePreviewSnapshot? = null
  private var accessLost = false
  private var recoveryFailure: RecipeFailure? = null

  val selectedOption = presentation.selectedOption

  fun selectOption(option: RecipePresentationOption?) {
    presentation.select(option)
    val success = previous ?: return
    previous = presentation.present().copy(retrievedAtMillis = success.retrievedAtMillis)
    mutableState.value =
        when (val state = mutableState.value) {
          is RecipesUiState.Success -> previous!!
          is RecipesUiState.Refreshing -> state.copy(previous = previous!!)
          is RecipesUiState.Error -> state.copy(previous = previous)
          else -> state
        }
  }

  init {
    viewModelScope.launch {
      previews.invalidations.collect { accessRevoked(RecipeFailureReason.ACCESS) }
    }
    viewModelScope.launch {
      val cached =
          try {
            previews.read()
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            null
          }
      if (!accessLost && preview == null && cached != null) {
        preview = cached
        val state = mutableState.value
        if (state == RecipesUiState.Idle ||
            (state is RecipesUiState.Error && state.previous == null))
            mutableState.value =
                RecipesUiState.Previews(
                    cached, online == false, (state as? RecipesUiState.Error)?.failure)
      }
    }
  }

  /** Network events never start provider requests; offline views contain exempted metadata only. */
  fun connectivityChanged(connected: Boolean?) {
    if (online == connected) return
    online = connected
    if (connected == false && !accessLost) {
      generation++
      request?.cancel()
      request = null
      previous = null
      showFailure(RecipeFailure(RecipeFailureReason.OFFLINE), preserveGate = true)
    } else if (mutableState.value is RecipesUiState.Previews) {
      mutableState.value =
          (mutableState.value as RecipesUiState.Previews).let {
            it.copy(
                offline = connected == false,
                failure =
                    if (it.failure?.reason == RecipeFailureReason.OFFLINE) recoveryFailure
                    else it.failure)
          }
    } else if (connected == true &&
        (mutableState.value as? RecipesUiState.Error)?.reason == RecipeFailureReason.OFFLINE) {
      mutableState.value =
          RecipesUiState.Error(recoveryFailure ?: RecipeFailure(RecipeFailureReason.NETWORK))
    }
  }

  fun retry() {
    val error =
        when (val state = mutableState.value) {
          is RecipesUiState.Error -> state.failure
          is RecipesUiState.Previews -> state.failure
          else -> null
        }
    if (error == null || gate.permits(error)) requestRecipes()
  }

  /** Duplicate submissions are coalesced; navigation/rotation never calls this automatically. */
  fun requestRecipes() {
    if (request?.isActive == true || accessLost || retryRemainingMillis.value > 0) return
    if (online == false) {
      showFailure(RecipeFailure(RecipeFailureReason.OFFLINE))
      return
    }
    val token = ++generation
    recoveryFailure = null
    gate.accept(null)
    mutableState.value = previous?.let(RecipesUiState::Refreshing) ?: RecipesUiState.Loading
    request =
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
          try {
            val result = repository.suggestRecipes()
            ensureActive()
            if (generation != token) return@launch
            when (result) {
              is RecipeRequestResult.Success -> {
                val time = clock.wallTimeMillis()
                val success =
                    RecipesUiState.Success(
                        fullMatchesFirst(result.recipes).map {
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
                previous = presentation.present().copy(retrievedAtMillis = time)
                preview =
                    RecipePreviewSnapshot(
                        result.recipes.map { RecipePreview(it.id, it.title, it.imageUrl) }, time)
                mutableState.value = previous!!
                save?.cancel()
                val snapshot = preview!!
                save =
                    viewModelScope.launch {
                      try {
                        previews.write(snapshot)
                      } catch (e: CancellationException) {
                        throw e
                      } catch (_: Exception) {
                        /* Live success remains usable. */
                      }
                    }
              }
              RecipeRequestResult.EmptyInventory -> {
                previous = null
                mutableState.value = RecipesUiState.EmptyInventory
              }
              is RecipeRequestResult.Failure -> showFailure(result.failure)
              RecipeRequestResult.Offline -> showFailure(RecipeFailure(RecipeFailureReason.OFFLINE))
              RecipeRequestResult.ServiceError ->
                  showFailure(RecipeFailure(RecipeFailureReason.SERVICE))
            }
          } catch (cancelled: CancellationException) {
            if (generation == token) mutableState.value = previous ?: RecipesUiState.Idle
            throw cancelled
          } catch (_: Exception) {
            // Defensive boundary for a faulty repository; cancellation still takes
            // precedence.
            ensureActive()
            if (generation == token) showFailure(RecipeFailure(RecipeFailureReason.UNKNOWN))
          }
        }
  }

  fun accessRevoked(reason: RecipeFailureReason) {
    generation++
    request?.cancel()
    request = null
    showFailure(RecipeFailure(reason))
  }

  private fun showFailure(error: RecipeFailure, preserveGate: Boolean = false) {
    if (error.reason != RecipeFailureReason.OFFLINE) recoveryFailure = error
    if (!preserveGate) gate.accept(error)
    if (error.reason in setOf(RecipeFailureReason.AUTHENTICATION, RecipeFailureReason.ACCESS)) {
      accessLost = true
      previous = null
      preview = null
      save?.cancel()
      viewModelScope.launch {
        try {
          previews.clear()
        } catch (e: CancellationException) {
          throw e
        } catch (_: Exception) {}
      }
    }
    mutableState.value =
        if (previous != null) RecipesUiState.Error(error, previous)
        else
            preview
                ?.takeUnless { accessLost }
                ?.let { RecipesUiState.Previews(it, online == false, error) }
                ?: RecipesUiState.Error(error)
  }
}
