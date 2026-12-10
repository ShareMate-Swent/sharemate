// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.functions.FirebaseFunctionsException
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.TimeoutCancellationException

/** SDK translation stays in model repositories, never ViewModels. Raw messages are ignored. */
internal fun firebaseRecipeFailure(error: Exception): RecipeFailure =
    when (error) {
      is TimeoutCancellationException -> RecipeFailure(RecipeFailureReason.TIMEOUT)
      is FirebaseNetworkException,
      is IOException -> RecipeFailure(RecipeFailureReason.NETWORK)
      is FirebaseFunctionsException ->
          recipeFailureFromRpc(
              error.code.name.lowercase(Locale.ROOT).replace('_', '-'), error.details)
      is FirebaseFirestoreException ->
          when (error.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                RecipeFailure(RecipeFailureReason.ACCESS)
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                RecipeFailure(RecipeFailureReason.AUTHENTICATION)
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                RecipeFailure(RecipeFailureReason.NETWORK)
            FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ->
                RecipeFailure(RecipeFailureReason.TIMEOUT)
            else -> RecipeFailure(RecipeFailureReason.SERVICE)
          }
      else -> RecipeFailure(RecipeFailureReason.UNKNOWN)
    }

/**
 * Includes the inventory read and SDK call; client timeout never cancels/refunds server quota. Kept
 * above the 30-second `suggestRecipes` callable timeout and below the SDK's 70-second default.
 */
internal const val RECIPE_REQUEST_TIMEOUT_MILLIS = 35000L
