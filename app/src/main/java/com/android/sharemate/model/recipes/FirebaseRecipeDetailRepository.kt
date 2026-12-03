// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** SDK adapter bound to a single household; credentials stay in the callable. */
class FirebaseRecipeDetailRepository
internal constructor(private val request: suspend (String) -> Any?) : RecipeDetailRepository {
  constructor(
      functions: () -> FirebaseFunctions,
      householdId: String
  ) : this({ id ->
    functions()
        .getHttpsCallable("getRecipeDetails")
        .call(mapOf("householdId" to householdId, "recipeId" to id))
        .await()
        .data
  })

  override suspend fun getDetails(recipeId: String): RecipeDetailResult {
    if (!isRecipeDetailId(recipeId))
        return RecipeDetailResult.Failure(RecipeDetailFailure.INVALID_ID)
    val response =
        try {
          request(recipeId).also { coroutineContext.ensureActive() }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          coroutineContext.ensureActive()
          return RecipeDetailResult.Failure(detailFailure(e))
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

private fun detailFailure(error: Exception): RecipeDetailFailure =
    when (error) {
      is IOException,
      is FirebaseNetworkException -> RecipeDetailFailure.OFFLINE
      is FirebaseFunctionsException ->
          when (error.code) {
            FirebaseFunctionsException.Code.UNAUTHENTICATED -> RecipeDetailFailure.AUTHENTICATION
            FirebaseFunctionsException.Code.PERMISSION_DENIED -> RecipeDetailFailure.ACCESS
            FirebaseFunctionsException.Code.INVALID_ARGUMENT -> RecipeDetailFailure.INVALID_ID
            FirebaseFunctionsException.Code.NOT_FOUND -> RecipeDetailFailure.NOT_FOUND
            FirebaseFunctionsException.Code.RESOURCE_EXHAUSTED -> RecipeDetailFailure.QUOTA
            FirebaseFunctionsException.Code.DATA_LOSS -> RecipeDetailFailure.MALFORMED
            FirebaseFunctionsException.Code.FAILED_PRECONDITION -> RecipeDetailFailure.CONFIGURATION
            FirebaseFunctionsException.Code.DEADLINE_EXCEEDED -> RecipeDetailFailure.TIMEOUT
            else -> RecipeDetailFailure.SERVICE
          }
      else -> RecipeDetailFailure.SERVICE
    }
