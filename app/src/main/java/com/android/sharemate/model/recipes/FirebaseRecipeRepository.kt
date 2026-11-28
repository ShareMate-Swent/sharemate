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

/** One immutable user/household context; provider credentials never enter the Android client. */
class FirebaseRecipeRepository
internal constructor(
    private val ingredients: suspend () -> List<String>,
    private val request: suspend (List<String>) -> Any?,
    private val ingredientExpiry: (suspend () -> List<IngredientWithExpiry>)? = null,
    private val diagnostic: (String, String) -> Unit = { id, reason ->
      Log.w("RecipeMetadata", "recipeId=$id reason=$reason")
    },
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
      expiryProvider?.let { expiry -> suspend { expiry.ingredients(householdId, userId) } })

  override suspend fun suggestRecipes(): RecipeRequestResult =
      try {
        // One fresh snapshot supplies both request names and expiry; never read the fridge twice.
        val fresh = ingredientExpiry?.invoke()
        val names = fresh?.map { it.ingredient.name }?.distinct()?.sorted() ?: ingredients()
        coroutineContext.ensureActive()
        if (names.isEmpty()) RecipeRequestResult.Success(emptyList())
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
          RecipeRequestResult.Success(
              decode(response).map { recipe ->
                recipe.copy(
                    usesExpiresSoonIngredients =
                        recipe.usedIngredients.any {
                          normalizeRecipeIngredientName(it.name) in soonNames
                        })
              })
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
          names == null -> "not-list"
          names.size != missingCount -> "count-mismatch"
          names.any { it !is String || it.isBlank() || it.length > MAX_RECIPE_TEXT_LENGTH } ->
              "invalid-name"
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
