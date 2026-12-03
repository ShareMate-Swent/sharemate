// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import android.util.Log
import com.google.firebase.functions.FirebaseFunctions
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await

/** Shared ceiling for recipe titles and ingredient names in the callable contract. */
private const val MAX_RECIPE_TEXT_LENGTH = 200

internal enum class RecipeDiagnosticReason(val value: String) {
  NOT_LIST("not-list"),
  COUNT_MISMATCH("count-mismatch"),
  INVALID_NAME("invalid-name")
}

internal const val RECIPE_DIAGNOSTIC_TAG = "RecipeMetadata"
private const val RECIPE_DIAGNOSTIC_FORMAT = "recipeId=%s reason=%s"

private fun logRecipeMetadata(id: String, reason: RecipeDiagnosticReason) {
  Log.w(RECIPE_DIAGNOSTIC_TAG, RECIPE_DIAGNOSTIC_FORMAT.format(id, reason.value))
}

/** One immutable user/household context; provider credentials never enter the Android client. */
class FirebaseRecipeRepository
internal constructor(
    private val ingredients: suspend () -> List<String>,
    private val request: suspend (List<String>) -> Any?,
    private val diagnostic: (String, RecipeDiagnosticReason) -> Unit = ::logRecipeMetadata,
    private val ingredientExpiry: (suspend () -> List<IngredientWithExpiry>)? = null,
) : RecipeRepository {
  constructor(
      functions: () -> FirebaseFunctions,
      provider: RecipeIngredientProvider,
      householdId: String,
      userId: String,
      expiryProvider: RecipeIngredientExpiryProvider? = null,
  ) : this(
      { provider.ingredients(householdId, userId) },
      { names ->
        functions()
            .getHttpsCallable("suggestRecipes")
            .call(mapOf("householdId" to householdId, "ingredients" to names))
            .await()
            .data
      },
      ::logRecipeMetadata,
      expiryProvider?.let { expiry -> suspend { expiry.ingredients(householdId, userId) } },
  )

  override suspend fun suggestRecipes(): RecipeRequestResult =
      try {
        kotlinx.coroutines.withTimeout(RECIPE_REQUEST_TIMEOUT_MILLIS) {
          // One fresh snapshot supplies both request names and expiry; never read the fridge twice.
          val fresh = ingredientExpiry?.invoke()
          val names = fresh?.map { it.ingredient.name }?.distinct()?.sorted() ?: ingredients()
          coroutineContext.ensureActive()
          if (names.isEmpty()) RecipeRequestResult.EmptyInventory
          else {
            val response = request(names)
            coroutineContext.ensureActive()
            val soonNames =
                fresh
                    .orEmpty()
                    .filter { it.status == IngredientExpiryStatus.EXPIRES_SOON }
                    .map { normalizeRecipeIngredientName(it.ingredient.name) }
                    .filter { it.isNotEmpty() }
                    .toSet()
            try {
              RecipeRequestResult.Success(
                  decode(response).map { recipe ->
                    recipe.copy(
                        usesExpiresSoonIngredients =
                            recipe.usedIngredients.any {
                              normalizeRecipeIngredientName(it.name) in soonNames
                            })
                  })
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
          val missingCount = count(row["missingIngredientCount"])
          val missingNames = decodeMissingNames(row, missingCount)
          val matchingCount = count(row["matchingIngredientCount"])
          val used =
              if (!row.containsKey("usedIngredients")) emptyList()
              else {
                val entries =
                    row["usedIngredients"] as? List<*> ?: error("Invalid used ingredients")
                require(entries.size == matchingCount)
                entries.map {
                  val name = (it as? Map<*, *>)?.get("name")
                  require(
                      name is String && name.isNotBlank() && name.length <= MAX_RECIPE_TEXT_LENGTH)
                  UsedRecipeIngredient(name)
                }
              }
          RecipeSuggestion(id, title, image, matchingCount, missingCount, missingNames, used)
        }
    require(recipes.map { it.id }.distinct().size == recipes.size)
    return recipes
  }

  /** Legacy absence is quiet; malformed cosmetic metadata degrades only this card. */
  private fun decodeMissingNames(row: Map<*, *>, missingCount: Int): List<String> {
    if (!row.containsKey("missingIngredients")) return emptyList()
    val names = row["missingIngredients"] as? List<*>
    val reason =
        when {
          names == null -> RecipeDiagnosticReason.NOT_LIST
          names.size != missingCount -> RecipeDiagnosticReason.COUNT_MISMATCH
          names.any {
            it !is String || it.isBlank() || it.trim().length > MAX_RECIPE_TEXT_LENGTH
          } -> RecipeDiagnosticReason.INVALID_NAME
          else -> null
        }
    if (reason != null) {
      diagnostic(row["id"] as String, reason)
      return emptyList()
    }
    return names.orEmpty().map { (it as String).trim() }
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
