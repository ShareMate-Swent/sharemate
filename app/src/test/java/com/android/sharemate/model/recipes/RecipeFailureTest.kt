// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeFailureTest {
  @Test
  fun versionedReasonsCarryOnlySupportedSafeRecoveryInformation() {
    val cases =
        mapOf(
            "cooldown" to RecipeFailureReason.COOLDOWN,
            "user_daily" to RecipeFailureReason.DAILY_QUOTA,
            "project_daily" to RecipeFailureReason.PROJECT_QUOTA,
            "provider_quota" to RecipeFailureReason.PROVIDER_QUOTA)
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
      assertEquals(
          if (expected == RecipeFailureReason.PROVIDER_QUOTA) null else 30000L,
          value.retryAfterMillis)
      assertEquals(
          if (expected in setOf(RecipeFailureReason.DAILY_QUOTA, RecipeFailureReason.PROJECT_QUOTA))
              123456L
          else null,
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
        RecipeFailure(RecipeFailureReason.QUOTA),
        recipeFailureFromRpc("resource-exhausted", details))
    assertEquals(
        RecipeFailure(RecipeFailureReason.ACCESS),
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
    val empty =
        FirebaseRecipeRepository(
            {
              reads++
              emptyList()
            },
            {
              requests++
              error("Must not call")
            })
    assertEquals(RecipeRequestResult.EmptyInventory, empty.suggestRecipes())
    assertEquals(1, reads)
    assertEquals(0, requests)
    val noMatches =
        FirebaseRecipeRepository(
            {
              reads++
              listOf("rice")
            },
            {
              requests++
              mapOf("recipes" to emptyList<Any>())
            })
    assertEquals(RecipeRequestResult.Success(emptyList()), noMatches.suggestRecipes())
    assertEquals(2, reads)
    assertEquals(1, requests)
    val failed =
        FirebaseRecipeRepository(
                { throw java.io.IOException("private inventory") }, { error("Must not call") })
            .suggestRecipes()
    assertEquals(RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.NETWORK)), failed)
    assertFalse(failed.toString().contains("private"))
  }

  @Test
  fun boundedInventoryAndDetailRequestsTimeoutWithoutBecomingEmptyOrHanging() = runTest {
    val inventory = async {
      FirebaseRecipeRepository(
              { CompletableDeferred<List<String>>().await() }, { error("Must not call") })
          .suggestRecipes()
    }
    val detail = async {
      FirebaseRecipeDetailRepository { CompletableDeferred<Any?>().await() }.getDetails("12")
    }
    advanceTimeBy(RECIPE_REQUEST_TIMEOUT_MILLIS)
    runCurrent()
    assertEquals(
        RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.TIMEOUT)), inventory.await())
    assertEquals(RecipeDetailResult.Failure(RecipeFailureReason.TIMEOUT), detail.await())
  }

  @Test
  fun failureAndExplicitRecoveryReadInventoryOnceEachAndNeverWriteIt() = runTest {
    val items =
        org.mockito.Mockito.mock(com.android.sharemate.model.item.ItemRepository::class.java)
    val stock =
        com.android.sharemate.model.item.Item(
            id = "rice",
            name = "Rice",
            quantity = 1,
            householdId = "home",
            ownerId = "alice",
            sharing = com.android.sharemate.model.item.ItemSharing.SHARED)
    org.mockito.Mockito.`when`(items.getFridgeItemsFromServer("home", "alice"))
        .thenReturn(listOf(stock))
    val provider = RecipeIngredientProvider(items)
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
    org.mockito.Mockito.verify(items, org.mockito.Mockito.times(2))
        .getFridgeItemsFromServer("home", "alice")
    org.mockito.Mockito.verifyNoMoreInteractions(items)
  }

  @Test
  fun inventorySdkFailuresRemainDistinctFromEmptyInventoryAndNeverContactTheProvider() = runTest {
    val cases =
        listOf(
            com.google.firebase.firestore.FirebaseFirestoreException(
                "private access",
                com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) to
                RecipeFailureReason.ACCESS,
            com.google.firebase.firestore.FirebaseFirestoreException(
                "private identity",
                com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED) to
                RecipeFailureReason.AUTHENTICATION,
            com.google.firebase.firestore.FirebaseFirestoreException(
                "private network",
                com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE) to
                RecipeFailureReason.NETWORK,
            com.google.firebase.firestore.FirebaseFirestoreException(
                "private timeout",
                com.google.firebase.firestore.FirebaseFirestoreException.Code.DEADLINE_EXCEEDED) to
                RecipeFailureReason.TIMEOUT,
            com.google.firebase.firestore.FirebaseFirestoreException(
                "private internal",
                com.google.firebase.firestore.FirebaseFirestoreException.Code.INTERNAL) to
                RecipeFailureReason.SERVICE,
            com.google.firebase.FirebaseNetworkException("private transport") to
                RecipeFailureReason.NETWORK,
            IllegalStateException("private unexpected") to RecipeFailureReason.UNKNOWN)
    var reads = 0
    var calls = 0
    for ((exception, expected) in cases) {
      val repo =
          FirebaseRecipeRepository(
              {
                reads++
                throw exception
              },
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
}
