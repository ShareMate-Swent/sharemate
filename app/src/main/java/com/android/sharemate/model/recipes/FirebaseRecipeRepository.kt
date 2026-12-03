// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import android.util.Log
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.io.IOException
import java.net.URI
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await

/** Shared ceiling for recipe titles and ingredient names in the callable contract. */
private const val MAX_RECIPE_TEXT_LENGTH = 200

/**
 * Fixed diagnostic reasons matching backend MISSING_NAME_REASONS in functions/recipes.js. Reasons
 * must never contain provider text.
 */
internal enum class RecipeDiagnosticReason(
    /** Fixed wire value shared with the backend diagnostic contract. */
    val value: String
) {
  NOT_LIST("not-list"),
  COUNT_MISMATCH("count-mismatch"),
  INVALID_NAME("invalid-name")
}

/** Log tag for recipe metadata diagnostics, also read by tests. */
internal const val RECIPE_DIAGNOSTIC_TAG = "RecipeMetadata"
private const val RECIPE_DIAGNOSTIC_FORMAT = "recipeId=%s reason=%s"

/** Production logger emitting only the validated recipe ID and fixed diagnostic reason. */
private fun logRecipeMetadata(id: String, reason: RecipeDiagnosticReason) {
  Log.w(RECIPE_DIAGNOSTIC_TAG, RECIPE_DIAGNOSTIC_FORMAT.format(id, reason.value))
}

/** One immutable user/household context; provider credentials never enter the Android client. */
class FirebaseRecipeRepository
internal constructor(
    private val ingredients: suspend () -> List<String>,
    private val request: suspend (List<String>) -> Any?,
    private val diagnostic: (String, RecipeDiagnosticReason) -> Unit,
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
      },
      ::logRecipeMetadata)

  override suspend fun suggestRecipes(): RecipeRequestResult =
      try {
        val names = ingredients()
        coroutineContext.ensureActive()
        if (names.isEmpty()) RecipeRequestResult.Success(emptyList())
        else {
          val response = request(names)
          coroutineContext.ensureActive()
          RecipeRequestResult.Success(decode(response))
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        coroutineContext.ensureActive()
        val offline =
            when (failure) {
              is IOException,
              is FirebaseNetworkException -> true
              is FirebaseFunctionsException ->
                  failure.code == FirebaseFunctionsException.Code.UNAVAILABLE
              is FirebaseFirestoreException ->
                  failure.code == FirebaseFirestoreException.Code.UNAVAILABLE
              else -> false
            }
        if (offline) RecipeRequestResult.Offline else RecipeRequestResult.ServiceError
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
          require(
              id.isNotBlank() &&
                  id.length <= 128 &&
                  title.isNotBlank() &&
                  title.length <= MAX_RECIPE_TEXT_LENGTH)
          val image =
              row["imageUrl"]?.let {
                require(it is String && it.length <= 2048)
                require(URI(it).scheme == "https" && !URI(it).host.isNullOrBlank())
                it
              }
          val missingCount = count(row["missingIngredientCount"])
          val missingNames = decodeMissingNames(row, missingCount)
          RecipeSuggestion(
              id, title, image, count(row["matchingIngredientCount"]), missingCount, missingNames)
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
