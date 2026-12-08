// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.recipes.RecipeFailureReason as Reason
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import com.google.firebase.firestore.FirebaseFirestoreException as StoreError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeFailureTest {
  @Test
  fun versionedReasonsCarryOnlySupportedSafeRecoveryInformation() {
    val cases =
        mapOf(
            "cooldown" to Reason.COOLDOWN,
            "user_daily" to Reason.DAILY_QUOTA,
            "project_daily" to Reason.PROJECT_QUOTA,
            "provider_quota" to Reason.PROVIDER_QUOTA)
    for ((reason, expected) in cases) {
      val value =
          recipeFailureFromRpc(
              "resource-exhausted",
              mapOf(
                  "version" to 1,
                  "reason" to reason,
                  "retryAfterMillis" to 30000L,
                  "resetAtEpochMillis" to 123456L))
      assertEquals(expected, value.reason)
      assertEquals(if (expected == Reason.PROVIDER_QUOTA) null else 30000L, value.retryAfterMillis)
      assertEquals(
          if (expected in setOf(Reason.DAILY_QUOTA, Reason.PROJECT_QUOTA)) 123456L else null,
          value.resetAtEpochMillis)
    }
    assertFalse(recipeFailureFromRpc("resource-exhausted", null).offersRetry)
  }

  @Test
  fun malformedMetadataCannotSpoofAuthorizationOrInventQuotaResets() {
    for (details in
        listOf(
            null,
            "raw secret message",
            mapOf("version" to 2, "reason" to "cooldown"),
            mapOf("version" to 1, "reason" to "unknown"))) assertEquals(
        RecipeFailure(Reason.QUOTA), recipeFailureFromRpc("resource-exhausted", details))
    assertEquals(
        RecipeFailure(Reason.ACCESS),
        recipeFailureFromRpc(
            "permission-denied",
            mapOf("version" to 1, "reason" to "cooldown", "retryAfterMillis" to 1)))
    for (value in
        listOf("1000", -1, 1.5, Double.NaN, Double.POSITIVE_INFINITY, 9007199254740992.0)) {
      val error =
          recipeFailureFromRpc(
              "resource-exhausted",
              mapOf(
                  "version" to 1,
                  "reason" to "user_daily",
                  "retryAfterMillis" to value,
                  "resetAtEpochMillis" to value))
      assertNull(error.retryAfterMillis)
      assertNull(error.resetAtEpochMillis)
    }
  }

  @Test
  fun inventoryAbsenceNoMatchesAndInventoryFailureAreDifferentWithOneRead() = runTest {
    var reads = 0
    var requests = 0
    var stock = emptyList<IngredientWithExpiry>()
    val response = mapOf("recipes" to emptyList<Any>())
    val repo =
        FirebaseRecipeRepository({ stock.also { reads++ } }, { response.also { requests++ } })
    assertEquals(RecipeRequestResult.EmptyInventory, repo.suggestRecipes())
    assertEquals(1, reads)
    assertEquals(0, requests)
    stock =
        listOf(
            IngredientWithExpiry(
                AvailableIngredient("rice", "rice", null), IngredientExpiryStatus.EXPIRES_SOON))
    assertEquals(RecipeRequestResult.Success(emptyList()), repo.suggestRecipes())
    assertEquals(2, reads)
    assertEquals(1, requests)
    val failed =
        FirebaseRecipeRepository(
                { throw java.io.IOException("private inventory") }, { error("Must not call") })
            .suggestRecipes()
    assertEquals(RecipeRequestResult.Failure(RecipeFailure(Reason.NETWORK)), failed)
    assertFalse(failed.toString().contains("private"))
  }

  @Test
  fun boundedInventoryAndDetailRequestsTimeoutWithoutBecomingEmptyOrHanging() = runTest {
    val never = CompletableDeferred<Nothing>()
    val inventory = async {
      FirebaseRecipeRepository({ never.await() }, { error("Must not call") }).suggestRecipes()
    }
    val detail = async { FirebaseRecipeDetailRepository { never.await() }.getDetails("12") }
    advanceTimeBy(RECIPE_REQUEST_TIMEOUT_MILLIS)
    runCurrent()
    assertEquals(RecipeRequestResult.Failure(RecipeFailure(Reason.TIMEOUT)), inventory.await())
    assertEquals(RecipeDetailResult.Failure(Reason.TIMEOUT), detail.await())
  }

  @Test
  fun failureAndExplicitRecoveryReadInventoryOnceEachAndNeverWriteIt() = runTest {
    val items = mock(com.android.sharemate.model.item.ItemRepository::class.java)
    val stock =
        com.android.sharemate.model.item.Item(
            id = "rice",
            name = "Rice",
            quantity = 1,
            householdId = "home",
            ownerId = "alice",
            sharing = com.android.sharemate.model.item.ItemSharing.SHARED)
    `when`(items.getFridgeItemsFromServer("home", "alice")).thenReturn(listOf(stock))
    val provider =
        RecipeIngredientExpiryProvider(
            RecipeIngredientProvider(items),
            ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()))
    var fail = true
    val repo =
        FirebaseRecipeRepository(
            { provider.ingredients("home", "alice") },
            {
              if (fail) throw java.io.IOException("private")
              mapOf("recipes" to emptyList<Any>())
            })
    assertTrue(repo.suggestRecipes() is RecipeRequestResult.Failure)
    fail = false
    assertEquals(RecipeRequestResult.Success(emptyList()), repo.suggestRecipes())
    verify(items, times(2)).getFridgeItemsFromServer("home", "alice")
    verifyNoMoreInteractions(items)
  }

  @Test
  fun inventorySdkFailuresRemainDistinctFromEmptyInventoryAndNeverContactTheProvider() = runTest {
    fun failure(code: StoreError.Code) = StoreError("private inventory", code)
    val cases =
        listOf(
            failure(StoreError.Code.PERMISSION_DENIED) to Reason.ACCESS,
            failure(StoreError.Code.UNAUTHENTICATED) to Reason.AUTHENTICATION,
            failure(StoreError.Code.UNAVAILABLE) to Reason.NETWORK,
            failure(StoreError.Code.DEADLINE_EXCEEDED) to Reason.TIMEOUT,
            failure(StoreError.Code.INTERNAL) to Reason.SERVICE,
            com.google.firebase.FirebaseNetworkException("private transport") to Reason.NETWORK,
            IllegalStateException("private unexpected") to Reason.UNKNOWN)
    var reads = 0
    var calls = 0
    for ((exception, expected) in cases) {
      val repo =
          FirebaseRecipeRepository(
              { throw exception.also { reads++ } },
              {
                calls++
                error("No provider after inventory failure")
              })
      val result = repo.suggestRecipes()
      assertEquals(RecipeRequestResult.Failure(RecipeFailure(expected)), result)
      assertFalse(result.toString().contains("private"))
    }
    assertEquals(cases.size, reads)
    assertEquals(0, calls)
  }

  @Test
  fun cancellingInventoryReadNeverBecomesAServiceFailure() = runTest {
    val request = async {
      FirebaseRecipeRepository({ throw CancellationException() }, { error("No provider call") })
          .suggestRecipes()
    }
    runCurrent()
    assertTrue(request.isCancelled)
  }
}
