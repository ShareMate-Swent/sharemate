// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

/** Provider identity uses positive integral IDs, bounded to exact JSON/JavaScript integers. */
fun isRecipeDetailId(id: String): Boolean =
    id.matches(Regex("[1-9][0-9]{0,15}")) &&
        (id.toLongOrNull() ?: Long.MAX_VALUE) <= 9007199254740991L

/** HTTPS permits opening a source; it does not certify that site's content. */
fun recipeHttpsUrl(value: String?): String? =
    try {
      value
          ?.takeIf { it.length <= 2048 }
          ?.let { java.net.URI(it) }
          ?.takeIf { it.scheme == "https" && !it.host.isNullOrBlank() && it.userInfo == null }
          ?.toASCIIString()
    } catch (_: IllegalArgumentException) {
      null
    } catch (_: java.net.URISyntaxException) {
      null
    }

data class RecipeDetailIngredient(
    val name: String,
    val amount: Double?,
    val unit: String?,
    val original: String?
)

data class RecipeDetailStep(val number: Int?, val text: String)

data class RecipeDetailSection(val name: String?, val steps: List<RecipeDetailStep>)
/**
 * Optional fields remain absent. Sections and steps retain provider array order. No persistent
 * cache.
 */
data class RecipeDetail(
    val id: String,
    val title: String,
    val imageUrl: String?,
    val ingredients: List<RecipeDetailIngredient>,
    val sections: List<RecipeDetailSection>,
    val instructionText: String?,
    val sourceUrl: String?,
    val partial: Boolean,
)

enum class RecipeDetailFailure(val retryable: Boolean = false) {
  AUTHENTICATION,
  ACCESS,
  INVALID_ID,
  NOT_FOUND,
  QUOTA,
  CONFIGURATION,
  OFFLINE(true),
  SERVICE(true),
  TIMEOUT(true),
  MALFORMED(true),
}

sealed interface RecipeDetailResult {
  data class Success(val recipe: RecipeDetail) : RecipeDetailResult

  data class Failure(val reason: RecipeDetailFailure) : RecipeDetailResult
}
/**
 * One household-bound repository. Only the selected detail is requested; never suggestions or
 * inventory writes.
 */
fun interface RecipeDetailRepository {
  suspend fun getDetails(recipeId: String): RecipeDetailResult
}
