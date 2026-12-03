// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.recipes.RecipeFailureReason as R
import com.google.firebase.firestore.FirebaseFirestoreException as StoreError
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeRecoveryContractTest {
  @Test
  fun rpcReasonsCannotSpoofCodesOrSupplyUnsafeRecoveryTimes() {
    val cases =
        listOf(
            Triple("authentication", "unauthenticated", R.AUTHENTICATION),
            Triple("access", "permission-denied", R.ACCESS),
            Triple("invalid_request", "invalid-argument", R.INVALID_REQUEST),
            Triple("not_found", "not-found", R.NOT_FOUND),
            Triple("timeout", "deadline-exceeded", R.TIMEOUT),
            Triple("service", "internal", R.SERVICE),
            Triple("service", "unavailable", R.SERVICE),
            Triple("malformed", "data-loss", R.MALFORMED),
            Triple("configuration", "failed-precondition", R.CONFIGURATION),
            Triple("cooldown", "resource-exhausted", R.COOLDOWN),
            Triple("user_daily", "resource-exhausted", R.DAILY_QUOTA),
            Triple("project_daily", "resource-exhausted", R.PROJECT_QUOTA),
            Triple("provider_quota", "resource-exhausted", R.PROVIDER_QUOTA))
    for ((reason, code, expected) in cases) {
      val row =
          mapOf(
              "version" to 1,
              "reason" to reason,
              "retryAfterMillis" to 2L,
              "resetAtEpochMillis" to 3L)
      assertEquals(expected, recipeFailureFromRpc(code, row).reason)
      assertEquals(
          RecipeFailure(if (code == "resource-exhausted") R.QUOTA else expected),
          recipeFailureFromRpc(code, null))
      val valid = recipeFailureFromRpc(code, row)
      val timed =
          expected.retryable || expected in setOf(R.COOLDOWN, R.DAILY_QUOTA, R.PROJECT_QUOTA)
      assertEquals(if (timed) 2L else null, valid.retryAfterMillis)
      assertEquals(
          if (expected in setOf(R.DAILY_QUOTA, R.PROJECT_QUOTA)) 3L else null,
          valid.resetAtEpochMillis)
      assertEquals(
          RecipeFailure(R.ACCESS),
          recipeFailureFromRpc("permission-denied", row + ("reason" to "cooldown")))
    }
    for (bad in
        listOf(
            null,
            "private",
            mapOf("version" to null),
            mapOf("version" to 2),
            mapOf("version" to 1, "reason" to "new"))) assertEquals(
        RecipeFailure(R.QUOTA), recipeFailureFromRpc("resource-exhausted", bad))
    for (value in
        listOf(null, "2", -1, 1.5, Double.NaN, Double.POSITIVE_INFINITY, 9007199254740992.0)) {
      val failure =
          recipeFailureFromRpc(
              "resource-exhausted",
              mapOf(
                  "version" to 1,
                  "reason" to "user_daily",
                  "retryAfterMillis" to value,
                  "resetAtEpochMillis" to value))
      assertNull(failure.retryAfterMillis)
      assertNull(failure.resetAtEpochMillis)
    }
  }

  @Test
  fun sdkErrorsAndClientTimeoutRemainTypedWithoutExposingMessages() = runTest {
    val cases =
        listOf(
            StoreError.Code.PERMISSION_DENIED to R.ACCESS,
            StoreError.Code.UNAUTHENTICATED to R.AUTHENTICATION,
            StoreError.Code.UNAVAILABLE to R.NETWORK,
            StoreError.Code.DEADLINE_EXCEEDED to R.TIMEOUT,
            StoreError.Code.INTERNAL to R.SERVICE)
    for ((code, expected) in cases) {
      val result =
          FirebaseRecipeDetailRepository { throw StoreError("private", code) }.getDetails("12")
      assertEquals(RecipeDetailResult.Failure(expected), result)
      assertFalse(result.toString().contains("private"))
    }
    assertEquals(
        RecipeFailure(R.NETWORK),
        firebaseRecipeFailure(com.google.firebase.FirebaseNetworkException("private")))
    assertEquals(RecipeFailure(R.UNKNOWN), firebaseRecipeFailure(IllegalStateException("private")))
    assertEquals(
        RecipeDetailResult.Failure(R.TIMEOUT),
        FirebaseRecipeDetailRepository { awaitCancellation() }.getDetails("12"))
  }
}
