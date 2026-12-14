// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Code <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import android.util.Log
import com.google.firebase.functions.FirebaseFunctions
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

/** Shared ceiling for recipe titles and ingredient names in the callable contract. */
internal const val MAX_RECIPE_TEXT_LENGTH = 200
/**
 * Maximum recipes per response; must match RESULT_LIMIT in functions/gemini-recipes.js. This build
 * opts in to it with [RESULT_LIMIT_PARAMETER]; older builds send none and get at most 10.
 */
internal const val RECIPE_RESULT_LIMIT = 15
/** Optional `suggestRecipes` request field asking for up to [RECIPE_RESULT_LIMIT] recipes. */
internal const val RESULT_LIMIT_PARAMETER = "resultLimit"
internal const val MAX_RECIPE_URL_LENGTH = 2048

/** Backend ceiling on request ingredients; must match MAX_INGREDIENTS in functions/recipes.js. */
internal const val MAX_RECIPE_REQUEST_INGREDIENTS = 50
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
    private val diagnostic: (String, RecipeDiagnosticReason) -> Unit = ::logRecipeMetadata,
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
            .call(
                mapOf(
                    "householdId" to householdId,
                    "ingredients" to names,
                    RESULT_LIMIT_PARAMETER to RECIPE_RESULT_LIMIT))
            .await()
            .data
      },
      ::logRecipeMetadata,
  )

  override suspend fun suggestRecipes(): RecipeRequestResult =
      try {
        withTimeout(RECIPE_REQUEST_TIMEOUT_MILLIS) { suggestFreshRecipes() }
      } catch (timeout: TimeoutCancellationException) {
        coroutineContext.ensureActive()
        RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.TIMEOUT))
      }

  private suspend fun suggestFreshRecipes(): RecipeRequestResult =
      try {
        // One fresh snapshot supplies both request names and expiry; never read the fridge twice.
        val fresh = snapshot()
        val expiringRequestNames = fresh.expiringRequestNames()
        val names =
            fresh
                .map { it.ingredient.name }
                .recipeRequestNames()
                .capRequestNames(expiringRequestNames)
        // Every qualifying stock contributes its request name, even when names are deduplicated.
        val expiringByIndex = names.map { it in expiringRequestNames }
        val legacyExpiringNames =
            expiringRequestNames
                .map(::normalizeRecipeIngredientName)
                .filter { it.isNotEmpty() }
                .toSet()
        coroutineContext.ensureActive()
        if (names.isEmpty()) RecipeRequestResult.EmptyInventory
        else {
          val response = request(names)
          coroutineContext.ensureActive()
          try {
            RecipeRequestResult.Success(
                decode(response, names, expiringByIndex, legacyExpiringNames))
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (_: Exception) {
            RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.MALFORMED))
          }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        coroutineContext.ensureActive()
        RecipeRequestResult.Failure(firebaseRecipeFailure(failure))
      }

  private fun decode(
      response: Any?,
      names: List<String>,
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
              isRecipeDetailId(id) && title.isNotBlank() && title.length <= MAX_RECIPE_TEXT_LENGTH)
          val image =
              row["imageUrl"]?.let {
                require(it is String)
                recipeHttpsUrl(it) ?: error("Invalid image")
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
              usesExpiringIngredients,
              indexes?.map { names[it] }.orEmpty())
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

/**
 * Keeps the request within the backend's [MAX_RECIPE_REQUEST_INGREDIENTS] limit so a large fridge
 * does not fail as an invalid request. Expiring names are kept first, then the remaining names in
 * their existing order; the result stays sorted like [recipeRequestNames].
 */
internal fun List<String>.capRequestNames(expiring: Set<String>): List<String> {
  if (size <= MAX_RECIPE_REQUEST_INGREDIENTS) return this
  val (urgent, others) = partition { it in expiring }
  return (urgent + others).take(MAX_RECIPE_REQUEST_INGREDIENTS).sorted()
}
