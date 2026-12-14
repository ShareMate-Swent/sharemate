// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

/** Only the provider's structured used-ingredient name; provider IDs are not fridge stock IDs. */
data class UsedRecipeIngredient(val name: String)

/** Minimal suggestion data; ingredient counts are supplied by the repository, not the UI. */
data class RecipeSuggestion(
    val id: String,
    val title: String,
    val imageUrl: String?,
    val matchingIngredientCount: Int,
    val missingIngredientCount: Int,
    /** Provider names in their original order; empty for legacy or degraded metadata. */
    val missingIngredients: List<String> = emptyList(),
    /** Empty means no reliable usage information in a legacy response. */
    val usedIngredients: List<UsedRecipeIngredient> = emptyList(),
    /**
     * Exact usage match to at least one expired or expires-soon available stock; never inferred
     * from the title.
     */
    val usesExpiringIngredients: Boolean = false,
    /**
     * Request names (normalized fridge names) the provider matched, in request order. Empty for
     * legacy or invalid metadata, where the recipe's fridge food is unknown.
     */
    val matchedIngredientNames: List<String> = emptyList(),
)

/** Service failures are values; cancellation must propagate rather than become an error. */
sealed interface RecipeRequestResult {
  data class Success(val recipes: List<RecipeSuggestion>) : RecipeRequestResult

  /** No eligible inventory, so the provider was never contacted. */
  data object EmptyInventory : RecipeRequestResult

  /** Typed recovery information for the failed request. */
  data class Failure(val failure: RecipeFailure) : RecipeRequestResult

  data object Offline : RecipeRequestResult

  data object ServiceError : RecipeRequestResult
}

/**
 * Request boundary for #341. A real implementation in #338 can obtain available ingredients
 * via #339 internally, without making the ViewModel depend on inventory or a service client.
 */
fun interface RecipeRepository {
  suspend fun suggestRecipes(): RecipeRequestResult
}
