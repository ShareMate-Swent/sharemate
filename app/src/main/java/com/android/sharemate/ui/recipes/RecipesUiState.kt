// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.recipes.FavoriteRecipe
import com.android.sharemate.model.recipes.RecipeFailure
import com.android.sharemate.model.recipes.RecipeFailureReason
import com.android.sharemate.model.recipes.RecipePreviewSnapshot

/**
 * Presentation data, not the service model from #338. IDs must be stable and unique within a list;
 * ingredient counts are supplied by the caller, not calculated by this UI.
 */
data class RecipeCardData(
    val id: String,
    val title: String,
    val imageUrl: String?,
    val matchingIngredientCount: Int,
    val missingIngredientCount: Int,
    /** Provider names in their original order; empty for legacy or degraded metadata. */
    val missingIngredients: List<String> = emptyList(),
    /** Used and missing ingredient names, stored with the recipe when it is starred. */
    val ingredientNames: List<String> = emptyList(),
    /** Fridge names the recipe uses, to find its food in the fridge; empty when unknown. */
    val matchedIngredientNames: List<String> = emptyList(),
) {
  init {
    require(matchingIngredientCount >= 0 && missingIngredientCount >= 0) {
      "Ingredient counts must be non-negative"
    }
  }
}

/**
 * Favourites shown by the Recipes tab, independent of the suggestion request state.
 *
 * @property items Stored favourites, newest first.
 * @property showing Whether the Favorites view replaces the suggestions.
 * @property limitReached Whether the last add was refused because the limit is reached.
 */
data class RecipeFavoritesUiState(
    val items: List<FavoriteRecipe> = emptyList(),
    val showing: Boolean = false,
    val limitReached: Boolean = false,
) {
  /** IDs of [items], to mark starred cards. */
  val ids: Set<String> = items.mapTo(mutableSetOf()) { it.id }
}

/** Typed reason used for feedback and retry eligibility. */
typealias RecipesErrorReason = RecipeFailureReason

/** Explicit request states. [Success] with an empty list renders the empty state. */
sealed interface RecipesUiState {
  /** No request has been made; opening the Recipes tab alone must not fetch data. */
  data object Idle : RecipesUiState

  data object Loading : RecipesUiState

  /** The fridge has no eligible stock for a request. */
  data object EmptyInventory : RecipesUiState

  data class Success(val recipes: List<RecipeCardData>, val retrievedAtMillis: Long? = null) :
      RecipesUiState

  /** Shows the last live result while an explicit refresh runs. */
  data class Refreshing(val previous: Success) : RecipesUiState

  /** Dated metadata with known [offline] status and the latest [failure], if any. */
  data class Previews(
      val snapshot: RecipePreviewSnapshot,
      val offline: Boolean,
      val failure: RecipeFailure? = null
  ) : RecipesUiState

  /** Failed request with [previous] live content only while that content is usable. */
  data class Error(val failure: RecipeFailure, val previous: Success? = null) : RecipesUiState {
    constructor(reason: RecipesErrorReason) : this(RecipeFailure(reason))

    val reason: RecipesErrorReason
      get() = failure.reason
  }
}

internal val RecipesUiState.liveResult: RecipesUiState.Success?
  get() =
      when (this) {
        is RecipesUiState.Success -> this
        is RecipesUiState.Refreshing -> previous
        is RecipesUiState.Error -> previous
        else -> null
      }

internal val RecipesUiState.recoveryError: RecipeFailure?
  get() =
      when (this) {
        is RecipesUiState.Error -> failure
        is RecipesUiState.Previews -> failure
        else -> null
      }
