// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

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
    /** Derived from exact structured usage and the request-time fridge snapshot. */
    val usesExpiringIngredients: Boolean = false,
) {
  init {
    require(matchingIngredientCount >= 0 && missingIngredientCount >= 0) {
      "Ingredient counts must be non-negative"
    }
  }
}

/** Typed reason used for feedback and retry eligibility. */
typealias RecipesErrorReason = com.android.sharemate.model.recipes.RecipeFailureReason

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
      val snapshot: com.android.sharemate.model.recipes.RecipePreviewSnapshot,
      val offline: Boolean,
      val failure: com.android.sharemate.model.recipes.RecipeFailure? = null
  ) : RecipesUiState

  /** Failed request with [previous] live content only while that content is usable. */
  data class Error(
      val failure: com.android.sharemate.model.recipes.RecipeFailure,
      val previous: Success? = null
  ) : RecipesUiState {
    constructor(
        reason: RecipesErrorReason
    ) : this(com.android.sharemate.model.recipes.RecipeFailure(reason))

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

internal val RecipesUiState.recoveryError: com.android.sharemate.model.recipes.RecipeFailure?
  get() =
      when (this) {
        is RecipesUiState.Error -> failure
        is RecipesUiState.Previews -> failure
        else -> null
      }
