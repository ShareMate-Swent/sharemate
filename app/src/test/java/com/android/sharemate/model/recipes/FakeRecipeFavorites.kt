// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * In-memory [RecipeFavoritesRepository] with the rules of [SharedPreferencesRecipeFavorites]:
 * invalid recipes are refused, no duplicates, newest first, at most [MAX_RECIPE_FAVORITES].
 *
 * @param initial Favourites already stored, newest first.
 */
class FakeRecipeFavorites(initial: List<FavoriteRecipe> = emptyList()) : RecipeFavoritesRepository {
  private val state = MutableStateFlow(initial)

  /** When true, writes fail like a refused disk commit: nothing changes and `add` returns false. */
  var failWrites = false

  /** Every recipe passed to [add], in call order. */
  val addCalls = mutableListOf<FavoriteRecipe>()

  /** Every id passed to [remove], in call order. */
  val removeCalls = mutableListOf<String>()

  override val favorites: Flow<List<FavoriteRecipe>> = state

  /** The current favourites, newest first. */
  val current: List<FavoriteRecipe>
    get() = state.value

  override suspend fun add(recipe: FavoriteRecipe): Boolean {
    addCalls += recipe
    val entry = sanitizeFavorite(recipe) ?: return false
    val stored = state.value
    return when {
      stored.any { it.id == entry.id } -> true
      stored.size >= MAX_RECIPE_FAVORITES || failWrites -> false
      else -> {
        state.value = listOf(entry) + stored
        true
      }
    }
  }

  override suspend fun remove(recipeId: String) {
    removeCalls += recipeId
    if (failWrites) return
    state.value = state.value.filterNot { it.id == recipeId }
  }
}
