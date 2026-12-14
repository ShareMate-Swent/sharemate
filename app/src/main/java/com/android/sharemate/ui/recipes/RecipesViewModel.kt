// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.sharemate.model.recipes.FavoriteRecipe
import com.android.sharemate.model.recipes.NoRecipeFavorites
import com.android.sharemate.model.recipes.RecipeClock
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.RecipeFavoritesRepository
import com.android.sharemate.model.recipes.RecipePreviewStore
import com.android.sharemate.model.recipes.RecipeRepository
import com.android.sharemate.model.recipes.RecipeRequestResult
import com.android.sharemate.model.recipes.SystemRecipeClock
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Graph-scoped state of the Recipes destination and its detail screen; only explicit actions start
 * requests.
 */
class RecipesViewModel
internal constructor(
    private val repository: RecipeRepository,
    private val recovery: RecipeListRecovery,
    private val clock: RecipeClock,
    favorites: RecipeFavoritesRepository = NoRecipeFavorites,
) : ViewModel() {
  /** Binds recovery to the caller's session-scoped preview store. */
  constructor(
      repository: RecipeRepository,
      previews: RecipePreviewStore,
      clock: RecipeClock = SystemRecipeClock,
      favorites: RecipeFavoritesRepository = NoRecipeFavorites,
  ) : this(repository, RecipeListRecovery(previews), clock, favorites)

  private val mutableState = MutableStateFlow<RecipesUiState>(RecipesUiState.Idle)
  val uiState = mutableState.asStateFlow()
  private val gate = RecipeRetryGate(viewModelScope, clock)
  val retryRemainingMillis = gate.remainingMillis

  /**
   * Whether [requestRecipes] would start a request now: none is running, access was not lost and no
   * retry cooldown runs. The UI enables Suggest Recipes from this, so it never drifts from the
   * guard.
   */
  val canRequestRecipes: StateFlow<Boolean> =
      combine(mutableState, retryRemainingMillis) { state, remaining ->
            state !is RecipesUiState.Loading &&
                state !is RecipesUiState.Refreshing &&
                !recovery.accessLost &&
                remaining == 0L
          }
          .stateIn(viewModelScope, SharingStarted.Eagerly, true)
  private var request: Job? = null
  private var generation = 0

  /**
   * Fridge names that the live suggestion [recipeId] uses, as long as that suggestion is shown.
   * Empty for a recipe outside the live result (a favourite or an offline preview), whose fridge
   * food is unknown.
   *
   * A cold per-id query rather than a `StateFlow`, because it is read by another layer (the recipe
   * details' [com.android.sharemate.model.recipes.RecipeCooking]), never by a composable: screens
   * collect the `StateFlow`s of their own ViewModel.
   */
  fun matchedIngredients(recipeId: String): Flow<Set<String>> =
      mutableState
          .map { state ->
            state.liveResult
                ?.recipes
                ?.firstOrNull { it.id == recipeId }
                ?.matchedIngredientNames
                ?.toSet()
                .orEmpty()
          }
          .distinctUntilChanged()

  private val favoriteActions = RecipeFavoriteActions(viewModelScope, favorites)
  private val showingFavorites = MutableStateFlow(false)

  /** Favourites of this user and household and whether the Favorites view is shown. */
  val favoritesState: StateFlow<RecipeFavoritesUiState> =
      combine(favoriteActions.items, showingFavorites, favoriteActions.limitReached) {
              items,
              showing,
              limitReached ->
            RecipeFavoritesUiState(items, showing, limitReached)
          }
          .stateIn(viewModelScope, SharingStarted.Eagerly, RecipeFavoritesUiState())

  /** Shows or hides the Favorites view; never starts a request or changes the suggestions. */
  fun showFavorites(show: Boolean) {
    showingFavorites.value = show
  }

  /**
   * Adds [recipeId] from the displayed live suggestions when [favorite] is true, and removes it
   * from the favourites otherwise.
   */
  fun setFavorite(recipeId: String, favorite: Boolean) {
    favoriteActions.setFavorite(recipeId, favorite) {
      mutableState.value.liveResult
          ?.recipes
          ?.firstOrNull { it.id == recipeId }
          ?.let { FavoriteRecipe(it.id, it.title, it.ingredientNames) }
    }
  }

  init {
    viewModelScope.launch {
      recovery.invalidations.collect { accessRevoked(RecipeFailureReason.ACCESS) }
    }
    viewModelScope.launch {
      recovery.restore { mutableState.value }?.let { mutableState.value = it }
    }
  }

  /** Network changes cancel obsolete requests and never initiate new ones. */
  fun connectivityChanged(connected: Boolean?) {
    mutableState.value =
        recovery.connectivityChanged(connected, mutableState.value) {
          cancelRequest()
          recovery.failure(
              mutableState.value, RecipeFailure(RecipeFailureReason.OFFLINE), viewModelScope)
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
    if (recovery.isOffline()) return showFailure(RecipeFailure(RecipeFailureReason.OFFLINE))
    val token = ++generation
    recovery.startRequest()
    gate.accept(null)
    mutableState.value =
        mutableState.value.liveResult?.let(RecipesUiState::Refreshing) ?: RecipesUiState.Loading
    request = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { fetch(token) }
  }

  private suspend fun fetch(token: Int) {
    try {
      val result = repository.suggestRecipes()
      coroutineContext.ensureActive()
      if (generation != token) return
      val state = responseState(result)
      if (state is RecipesUiState.Error) return showFailure(state.failure)
      if (state is RecipesUiState.Success) {
        val time = clock.wallTimeMillis()
        mutableState.value = state.copy(retrievedAtMillis = time)
        recovery.save((result as RecipeRequestResult.Success).recipes, time, viewModelScope)
      } else mutableState.value = state
    } catch (cancelled: CancellationException) {
      if (generation == token)
          mutableState.value = mutableState.value.liveResult ?: RecipesUiState.Idle
      throw cancelled
    } catch (_: Exception) {
      coroutineContext.ensureActive()
      if (generation == token) showFailure(RecipeFailure(RecipeFailureReason.UNKNOWN))
    }
  }

  /** Cancels the active request and drops content tied to the revoked identity. */
  fun accessRevoked(reason: RecipeFailureReason) {
    cancelRequest()
    showFailure(RecipeFailure(reason))
  }

  private fun cancelRequest() {
    generation++
    request?.cancel()
    request = null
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
                      it.usedIngredients.map { used -> used.name } + it.missingIngredients,
                      it.matchedIngredientNames,
                  )
                })
        RecipeRequestResult.Offline -> RecipesUiState.Error(RecipesErrorReason.OFFLINE)
        RecipeRequestResult.ServiceError -> RecipesUiState.Error(RecipesErrorReason.SERVICE)
        RecipeRequestResult.EmptyInventory -> RecipesUiState.EmptyInventory
        is RecipeRequestResult.Failure -> RecipesUiState.Error(result.failure)
      }

  private fun showFailure(error: RecipeFailure) {
    gate.accept(error)
    mutableState.value = recovery.failure(mutableState.value, error, viewModelScope)
  }
}
