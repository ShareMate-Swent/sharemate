// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import com.google.firebase.functions.FirebaseFunctions
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** One callable transport shared by the production factory and the public repository adapter. */
internal fun recipeDetailCallable(
    functions: () -> FirebaseFunctions,
    householdId: String,
): suspend (String) -> Any? = { id ->
  functions()
      .getHttpsCallable("getRecipeDetails")
      .call(mapOf("householdId" to householdId, "recipeId" to id))
      .await()
      .data
}

/** SDK adapter bound to a single household; credentials stay in the callable. */
class FirebaseRecipeDetailRepository
internal constructor(private val request: suspend (String) -> Any?) : RecipeDetailRepository {
  constructor(
      functions: () -> FirebaseFunctions,
      householdId: String
  ) : this(recipeDetailCallable(functions, householdId))

  override suspend fun getDetails(recipeId: String): RecipeDetailResult {
    if (!isRecipeDetailId(recipeId))
        return RecipeDetailResult.Failure(RecipeDetailFailure.INVALID_ID)
    val response =
        try {
          kotlinx.coroutines
              .withTimeout(RECIPE_REQUEST_TIMEOUT_MILLIS) { request(recipeId) }
              .also { coroutineContext.ensureActive() }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
          coroutineContext.ensureActive()
          return RecipeDetailResult.Failure(RecipeFailure(RecipeFailureReason.TIMEOUT))
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          coroutineContext.ensureActive()
          return RecipeDetailResult.Failure(firebaseRecipeFailure(e))
        }
    return try {
      RecipeDetailResult.Success(
          withContext(Dispatchers.Default) { decodeRecipeDetail(response, recipeId) })
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      RecipeDetailResult.Failure(RecipeDetailFailure.MALFORMED)
    }
  }
}
