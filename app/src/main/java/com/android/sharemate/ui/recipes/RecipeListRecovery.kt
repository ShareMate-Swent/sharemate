// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import android.util.Log
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.RecipePreview
import com.android.sharemate.model.recipes.RecipePreviewSnapshot
import com.android.sharemate.model.recipes.RecipePreviewStore
import com.android.sharemate.model.recipes.RecipeSuggestion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Owns cached previews, connectivity and access for one recipe list. */
internal class RecipeListRecovery(
    private val store: RecipePreviewStore,
    private val logFailure: (String) -> Unit = {
      Log.w("RecipePreviews", "Preview cache $it failed")
    },
) {
  val invalidations = store.invalidations

  var accessLost = false
    private set

  private var online: Boolean? = null
  private var preview: RecipePreviewSnapshot? = null
  private var lastFailure: RecipeFailure? = null
  private var save: Job? = null

  fun isOffline() = online == false

  suspend fun restore(current: () -> RecipesUiState): RecipesUiState? {
    val cached = cacheOperation("read") { store.read() } ?: return null
    if (accessLost || preview != null) return null
    preview = cached
    val state = current()
    val canShowPreview =
        state == RecipesUiState.Idle || state is RecipesUiState.Error && state.previous == null
    return if (canShowPreview) RecipesUiState.Previews(cached, isOffline(), state.recoveryError)
    else null
  }

  fun connectivityChanged(
      connected: Boolean?,
      state: RecipesUiState,
      whenOffline: () -> RecipesUiState,
  ): RecipesUiState {
    if (connected == online) return state
    online = connected
    if (isOffline() && !accessLost) return whenOffline()
    if (state is RecipesUiState.Previews) {
      val failure =
          if (state.failure?.reason == RecipeFailureReason.OFFLINE) lastFailure else state.failure
      return state.copy(offline = isOffline(), failure = failure)
    }
    return if (connected == true && state.recoveryError?.reason == RecipeFailureReason.OFFLINE)
        RecipesUiState.Error(lastFailure ?: RecipeFailure(RecipeFailureReason.NETWORK))
    else state
  }

  fun startRequest() {
    lastFailure = null
  }

  fun save(recipes: List<RecipeSuggestion>, time: Long, scope: CoroutineScope) {
    val snapshot =
        RecipePreviewSnapshot(recipes.map { RecipePreview(it.id, it.title, it.imageUrl) }, time)
    preview = snapshot
    save?.cancel()
    save = scope.launch { cacheOperation("write") { store.write(snapshot) } }
  }

  fun failure(state: RecipesUiState, error: RecipeFailure, scope: CoroutineScope): RecipesUiState {
    if (error.reason != RecipeFailureReason.OFFLINE) lastFailure = error
    if (error.reason == RecipeFailureReason.AUTHENTICATION ||
        error.reason == RecipeFailureReason.ACCESS) {
      accessLost = true
      preview = null
      save?.cancel()
      scope.launch { cacheOperation("clear") { store.clear() } }
    }
    val live = state.liveResult.takeUnless { accessLost || isOffline() }
    val cached = preview
    return if (live == null && cached != null) RecipesUiState.Previews(cached, isOffline(), error)
    else RecipesUiState.Error(error, live)
  }

  private suspend fun <T> cacheOperation(name: String, operation: suspend () -> T): T? =
      try {
        operation()
      } catch (failure: Exception) {
        if (failure is CancellationException) throw failure
        logFailure(name)
        null
      }
}
