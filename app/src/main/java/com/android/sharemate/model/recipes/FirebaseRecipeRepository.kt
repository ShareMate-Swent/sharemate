// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import com.google.firebase.functions.FirebaseFunctions
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await

/** One immutable user/household context; provider credentials never enter the Android client. */
class FirebaseRecipeRepository
internal constructor(
    private val ingredients: suspend () -> List<String>,
    private val request: suspend (List<String>) -> Any?,
) : RecipeRepository {
  constructor(
      functions: () -> FirebaseFunctions,
      provider: RecipeIngredientProvider,
      householdId: String,
      userId: String,
  ) : this(
      { provider.ingredients(householdId, userId) },
      { names ->
        functions()
            .getHttpsCallable("suggestRecipes")
            .call(mapOf("householdId" to householdId, "ingredients" to names))
            .await()
            .data
      })

  override suspend fun suggestRecipes(): RecipeRequestResult =
      try {
        kotlinx.coroutines.withTimeout(RECIPE_REQUEST_TIMEOUT_MILLIS) {
          val names = ingredients()
          coroutineContext.ensureActive()
          if (names.isEmpty()) RecipeRequestResult.EmptyInventory
          else {
            val response = request(names)
            coroutineContext.ensureActive()
            try {
              RecipeRequestResult.Success(decode(response))
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (_: Exception) {
              RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.MALFORMED))
            }
          }
        }
      } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
        coroutineContext.ensureActive()
        RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.TIMEOUT))
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        coroutineContext.ensureActive()
        RecipeRequestResult.Failure(firebaseRecipeFailure(failure))
      }

  private fun decode(response: Any?): List<RecipeSuggestion> {
    val rows =
        (response as? Map<*, *>)?.get("recipes") as? List<*> ?: error("Invalid recipe response")
    require(rows.size <= 10)
    val recipes =
        rows.map { value ->
          val row = value as? Map<*, *> ?: error("Invalid recipe")
          val id = row["id"] as? String ?: error("Missing recipe ID")
          val title = row["title"] as? String ?: error("Missing title")
          require(isRecipeDetailId(id) && title.isNotBlank() && title.length <= 200)
          val image =
              row["imageUrl"]?.let {
                require(it is String)
                recipeHttpsUrl(it) ?: error("Invalid image")
              }
          RecipeSuggestion(
              id,
              title,
              image,
              count(row["matchingIngredientCount"]),
              count(row["missingIngredientCount"]))
        }
    require(recipes.map { it.id }.distinct().size == recipes.size)
    return recipes
  }

  private fun count(value: Any?): Int {
    val number = (value as? Number)?.toDouble() ?: error("Missing ingredient count")
    require(
        number.isFinite() &&
            number in 0.0..Int.MAX_VALUE.toDouble() &&
            number == number.toInt().toDouble())
    return number.toInt()
  }

  companion object {
    const val REGION = "europe-west6"
  }
}
