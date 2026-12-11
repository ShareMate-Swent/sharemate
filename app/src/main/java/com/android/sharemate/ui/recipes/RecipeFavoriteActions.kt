// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.recipes.FavoriteRecipe
import com.android.sharemate.model.recipes.MAX_RECIPE_FAVORITES
import com.android.sharemate.model.recipes.RecipeFavoritesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Favourite state and starring shared by the suggestion and detail ViewModels.
 *
 * @param scope The owning ViewModel's scope; collection and writes run in it. A write already
 *   started still finishes when this scope ends if [repository] runs it elsewhere, as
 *   [com.android.sharemate.model.recipes.OutlivingRecipeFavorites] does in the app.
 */
internal class RecipeFavoriteActions(
    private val scope: CoroutineScope,
    private val repository: RecipeFavoritesRepository,
) {
  private val refused = MutableStateFlow(false)

  /** Stored favourites, newest first; empty when they cannot be read. */
  val items: StateFlow<List<FavoriteRecipe>> =
      repository.favorites
          .catch { emit(emptyList()) }
          // A refused add changes nothing, so any later list change ends that refusal.
          .onEach { refused.value = false }
          .stateIn(scope, SharingStarted.Eagerly, emptyList())

  /** True after an add was refused while the limit is reached; removing one clears it. */
  val limitReached: StateFlow<Boolean> =
      combine(refused, items) { wasRefused, stored ->
            wasRefused && stored.size >= MAX_RECIPE_FAVORITES
          }
          .stateIn(scope, SharingStarted.Eagerly, false)

  /**
   * Makes [id] a favourite when [favorite] is true, adding the recipe [build] returns, if any, and
   * removes it otherwise. It follows the state the user asked for, never the collected list, which
   * can be stale; both writes are safe to repeat, so a quick double tap changes nothing more.
   */
  fun setFavorite(id: String, favorite: Boolean, build: () -> FavoriteRecipe?) {
    if (!favorite) {
      scope.launch { repository.remove(id) }
      return
    }
    val recipe = build() ?: return
    scope.launch { refused.value = !repository.add(recipe) }
  }
}
