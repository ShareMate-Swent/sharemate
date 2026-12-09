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
internal const val MAX_RECIPE_TEXT_LENGTH = 200
internal const val RECIPE_RESULT_LIMIT = 10
internal const val MAX_RECIPE_URL_LENGTH = 2048
private const val USED_INGREDIENTS = "usedIngredients"
private const val INGREDIENT_NAME = "name"

/**
 * Fixed diagnostic reasons matching backend metadata reasons in functions/recipes.js. Reasons must
 * never contain provider text.
 */
internal enum class RecipeDiagnosticReason(
    /** Fixed wire value shared with the backend diagnostic contract. */
    val value: String
) {
  NOT_LIST("not-list"),
  COUNT_MISMATCH("count-mismatch"),
  INVALID_NAME("invalid-name"),
  USED_NOT_LIST("used-not-list"),
  USED_COUNT_MISMATCH("used-count-mismatch"),
  USED_INVALID_NAME("used-invalid-name")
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
    private val snapshot: suspend () -> List<IngredientWithExpiry>,
    private val request: suspend (List<String>) -> Any?,
    private val diagnostic: (String, RecipeDiagnosticReason) -> Unit,
) : RecipeRepository {
  constructor(
      functions: () -> FirebaseFunctions,
      provider: RecipeIngredientExpiryProvider,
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
      ::logRecipeMetadata,
  )

  override suspend fun suggestRecipes(): RecipeRequestResult =
      try {
        // One fresh snapshot supplies both request names and expiry; never read the fridge twice.
        val fresh = snapshot()
        val names = fresh.map { it.ingredient.name }.recipeRequestNames()
        val expiringRequestNames = fresh.expiringRequestNames()
        // Every qualifying stock contributes its request name, even when names are deduplicated.
        val expiringByIndex = names.map { it in expiringRequestNames }
        val legacyExpiringNames =
            expiringRequestNames
                .map(::normalizeRecipeIngredientName)
                .filter { it.isNotEmpty() }
                .toSet()
        coroutineContext.ensureActive()
        if (names.isEmpty()) RecipeRequestResult.Success(emptyList())
        else {
          val response = request(names)
          coroutineContext.ensureActive()
          RecipeRequestResult.Success(decode(response, expiringByIndex, legacyExpiringNames))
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

  private fun decode(
      response: Any?,
      expiringByIndex: List<Boolean>,
      legacyExpiringNames: Set<String>,
  ): List<RecipeSuggestion> {
    val rows =
        (response as? Map<*, *>)?.get("recipes") as? List<*> ?: error("Invalid recipe response")
    require(rows.size <= RECIPE_RESULT_LIMIT)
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
                require(it is String && it.length <= MAX_RECIPE_URL_LENGTH)
                require(URI(it).scheme == "https" && !URI(it).host.isNullOrBlank())
                it
              }
          val missingCount = count(row["missingIngredientCount"])
          val missingNames = decodeMissingNames(row, missingCount)
          val matchingCount = count(row["matchingIngredientCount"])
          val used = decodeUsedIngredients(row, id, matchingCount)
          val indexes =
              matchedIngredientIndexesV1(row["matchedIngredientIndexesV1"], expiringByIndex.size)
          val usesExpiringIngredients =
              indexes?.any { expiringByIndex[it] }
                  ?: used.any { normalizeRecipeIngredientName(it.name) in legacyExpiringNames }
          RecipeSuggestion(
              id,
              title,
              image,
              matchingCount,
              missingCount,
              missingNames,
              used,
              usesExpiringIngredients)
        }
    require(recipes.map { it.id }.distinct().size == recipes.size)
    return recipes
  }

  private fun decodeUsedIngredients(
      row: Map<*, *>,
      id: String,
      matchingCount: Int,
  ): List<UsedRecipeIngredient> {
    if (!row.containsKey(USED_INGREDIENTS)) return emptyList()
    val entries = row[USED_INGREDIENTS] as? List<*>
    val names = entries?.map { ((it as? Map<*, *>)?.get(INGREDIENT_NAME) as? String)?.trim() }
    val reason =
        when {
          names == null -> RecipeDiagnosticReason.USED_NOT_LIST
          names.size != matchingCount -> RecipeDiagnosticReason.USED_COUNT_MISMATCH
          names.any { it.isNullOrEmpty() || it.length > MAX_RECIPE_TEXT_LENGTH } ->
              RecipeDiagnosticReason.USED_INVALID_NAME
          else -> return names.filterNotNull().map(::UsedRecipeIngredient)
        }
    diagnostic(id, reason)
    return emptyList()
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

private fun List<IngredientWithExpiry>.expiringRequestNames(): Set<String> =
    asSequence()
        .filter {
          it.status == IngredientExpiryStatus.EXPIRED ||
              it.status == IngredientExpiryStatus.EXPIRES_SOON
        }
        .map { it.ingredient.name }
        .toSet()
