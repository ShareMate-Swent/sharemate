// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Runs the writes of [delegate] in [scope], so a write that has started still finishes when its
 * caller is cancelled: leaving a recipe's details right after tapping its star no longer loses the
 * star. The caller still waits for the result while it is alive.
 *
 * @param delegate Stores the favourites.
 * @param scope Outlives every screen; the app passes its process scope.
 */
class OutlivingRecipeFavorites(
    private val delegate: RecipeFavoritesRepository,
    private val scope: CoroutineScope,
) : RecipeFavoritesRepository {
  override val favorites: Flow<List<FavoriteRecipe>> = delegate.favorites

  override suspend fun add(recipe: FavoriteRecipe): Boolean =
      scope.async { delegate.add(recipe) }.await()

  override suspend fun remove(recipeId: String) {
    scope.launch { delegate.remove(recipeId) }.join()
  }
}
