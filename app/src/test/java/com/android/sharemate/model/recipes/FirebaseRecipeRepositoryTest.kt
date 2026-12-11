// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Code <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.item.ExpirationDates
import com.android.sharemate.model.item.Item
import com.android.sharemate.model.item.ItemRepository
import com.android.sharemate.model.user.ExpirationPreferences
import com.android.sharemate.model.user.ExpirationPreferencesProvider
import com.android.sharemate.model.user.ExpirationPreferencesRepository
import com.android.sharemate.model.user.FakeExpirationPreferencesRepository
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.FirebaseFirestoreException.Code as FirestoreCode
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.google.firebase.functions.FirebaseFunctionsException.Code as FunctionCode
import com.google.firebase.functions.HttpsCallableReference
import com.google.firebase.functions.HttpsCallableResult
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FirebaseRecipeRepositoryTest {
  private val milkSnapshot =
      listOf(
          IngredientWithExpiry(
              AvailableIngredient("milk", "milk", null), IngredientExpiryStatus.NOT_EXPIRED_YET))

  private fun expiryProvider(items: ItemRepository) =
      RecipeIngredientExpiryProvider(
          RecipeIngredientProvider(items),
          ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
      )

  private fun row(image: Any? = "https://example.org/soup.jpg") =
      mapOf(
          "id" to "12",
          "title" to "Soup",
          "imageUrl" to image,
          "matchingIngredientCount" to 2.0,
          "missingIngredientCount" to 1L)

  private fun repository(response: Any?) =
      FirebaseRecipeRepository({ milkSnapshot }, { response }, diagnostic = { _, _ -> })

  @Test
  fun missingNamesAreDecodedWithoutReorderingOrRecomputingMatches() = runTest {
    for (names in listOf(emptyList(), listOf("Salt"), listOf("Onion", "Salt", "Pepper"))) {
      val wire =
          row() + mapOf("missingIngredientCount" to names.size, "missingIngredients" to names)
      val result =
          repository(mapOf("recipes" to listOf(wire))).suggestRecipes()
              as RecipeRequestResult.Success
      assertEquals(names, result.recipes.single().missingIngredients)
      assertEquals(names.size, result.recipes.single().missingIngredientCount)
    }
  }

  @Test
  fun malformedMissingNamesDegradeOnlyTheirRowAndEmitSafeDiagnostics() = runTest {
    for ((names, reason) in
        listOf(
            null to RecipeDiagnosticReason.NOT_LIST,
            "Salt" to RecipeDiagnosticReason.NOT_LIST,
            emptyList<String>() to RecipeDiagnosticReason.COUNT_MISMATCH,
            listOf("Salt", "Onion") to RecipeDiagnosticReason.COUNT_MISMATCH,
            listOf(12) to RecipeDiagnosticReason.INVALID_NAME,
            listOf("") to RecipeDiagnosticReason.INVALID_NAME,
            listOf("   ") to RecipeDiagnosticReason.INVALID_NAME,
            listOf(null) to RecipeDiagnosticReason.INVALID_NAME,
            listOf("  " + "x".repeat(201) + "  ") to RecipeDiagnosticReason.INVALID_NAME)) {
      val diagnostics = mutableListOf<Pair<String, RecipeDiagnosticReason>>()
      val bad = row() + mapOf("id" to "13", "missingIngredients" to names)
      val good = row() + mapOf("id" to "14", "missingIngredients" to listOf("salt"))
      val repo =
          FirebaseRecipeRepository(
              { milkSnapshot },
              { mapOf("recipes" to listOf(good, bad, row() + ("id" to "15"))) },
              diagnostic = { id, why -> diagnostics += id to why })
      val actual = (repo.suggestRecipes() as RecipeRequestResult.Success).recipes
      assertEquals(listOf("14", "13", "15"), actual.map { it.id })
      assertEquals(listOf("salt"), actual[0].missingIngredients)
      assertEquals(1, actual[1].missingIngredientCount)
      assertTrue(actual[1].missingIngredients.isEmpty())
      assertEquals(listOf("13" to reason), diagnostics)
    }
  }

  @Test
  fun legacyAbsentMissingNamesWithPositiveCountRemainsCountOnly() = runTest {
    val wire = row() + ("missingIngredientCount" to 3)
    val actual =
        repository(mapOf("recipes" to listOf(wire))).suggestRecipes() as RecipeRequestResult.Success
    assertEquals(3, actual.recipes.single().missingIngredientCount)
    assertTrue(actual.recipes.single().missingIngredients.isEmpty())
  }

  @Test
  fun missingNameBoundariesAndPaddingFollowTheBackendContract() = runTest {
    for ((raw, expected) in
        listOf(
            "x".repeat(200) to "x".repeat(200),
            " salt " to "salt",
            "  " + "x".repeat(200) + "  " to "x".repeat(200))) {
      val wire = row() + mapOf("missingIngredientCount" to 1, "missingIngredients" to listOf(raw))
      val actual =
          repository(mapOf("recipes" to listOf(wire))).suggestRecipes()
              as RecipeRequestResult.Success
      assertEquals(listOf(expected), actual.recipes.single().missingIngredients)
    }
  }

  @Test
  fun successEmptyAndMissingOptionalImage() = runTest {
    val success =
        repository(mapOf("recipes" to listOf(row()))).suggestRecipes()
            as RecipeRequestResult.Success
    assertEquals(
        listOf(RecipeSuggestion("12", "Soup", "https://example.org/soup.jpg", 2, 1)),
        success.recipes)
    assertEquals(
        RecipeRequestResult.Success(emptyList()),
        repository(mapOf("recipes" to emptyList<Any>())).suggestRecipes())
    for (r in listOf(row(null), row() - "imageUrl")) {
      assertNull(
          (repository(mapOf("recipes" to listOf(r))).suggestRecipes()
                  as RecipeRequestResult.Success)
              .recipes
              .single()
              .imageUrl)
    }
  }

  @Test
  fun acceptsExactlyTheResultLimitOfGeneratedIds() = runTest {
    val ids = List(RECIPE_RESULT_LIMIT) { (1_000_000_000_000_000L + it).toString() }
    val result =
        repository(mapOf("recipes" to ids.map { row() + ("id" to it) })).suggestRecipes()
            as RecipeRequestResult.Success
    assertEquals(ids, result.recipes.map { it.id })
  }

  @Test
  fun rejectsMalformedResponsesWithoutThrowingToUi() = runTest {
    val invalidRows =
        listOf(
            null,
            row() - "title",
            row() + ("title" to " "),
            row() + ("title" to "x".repeat(201)),
            row() + ("id" to "0"),
            row() + ("matchingIngredientCount" to -1),
            row() + ("missingIngredientCount" to 1.5),
            row() + ("missingIngredientCount" to Double.NaN),
            row("file:///private.jpg"),
            row(12),
            row() + ("missingIngredientCount" to 2147483648L))
    val invalidResponses =
        listOf(
            null,
            emptyMap<String, Any>(),
            mapOf("recipes" to "bad"),
            mapOf("recipes" to listOf(row(), row())),
            mapOf("recipes" to List(RECIPE_RESULT_LIMIT + 1) { row() + ("id" to "${it + 1}") })) +
            invalidRows.map { mapOf("recipes" to listOf(it)) }
    val malformed = RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.MALFORMED))
    for (response in invalidResponses) assertEquals(
        malformed, repository(response).suggestRecipes())
  }

  private fun functionFailure(code: FirebaseFunctionsException.Code): FirebaseFunctionsException =
      mock(FirebaseFunctionsException::class.java).also { `when`(it.code).thenReturn(code) }

  @Test
  fun mapsNetworkServiceAndInventoryFailures() = runTest {
    assertFalse(recipeFailureFromRpc("resource-exhausted", null).offersRetry)
    fun firestore(code: FirestoreCode) = FirebaseFirestoreException("private", code)
    for ((failure, reason) in
        listOf(
            IOException("private") to RecipeFailureReason.NETWORK,
            com.google.firebase.FirebaseNetworkException("private") to RecipeFailureReason.NETWORK,
            firestore(FirestoreCode.UNAVAILABLE) to RecipeFailureReason.NETWORK,
            firestore(FirestoreCode.PERMISSION_DENIED) to RecipeFailureReason.ACCESS,
            firestore(FirestoreCode.UNAUTHENTICATED) to RecipeFailureReason.AUTHENTICATION,
            firestore(FirestoreCode.DEADLINE_EXCEEDED) to RecipeFailureReason.TIMEOUT,
            firestore(FirestoreCode.INTERNAL) to RecipeFailureReason.SERVICE,
            functionFailure(FunctionCode.UNAVAILABLE) to RecipeFailureReason.SERVICE,
            functionFailure(FunctionCode.RESOURCE_EXHAUSTED) to RecipeFailureReason.QUOTA,
            functionFailure(FunctionCode.INTERNAL) to RecipeFailureReason.SERVICE,
            IllegalStateException("private") to RecipeFailureReason.UNKNOWN)) {
      var reads = 0
      val snapshot: suspend () -> List<IngredientWithExpiry> = { throw failure.also { reads++ } }
      val inventory = FirebaseRecipeRepository(snapshot, { throw AssertionError("Must not call") })
      val service = FirebaseRecipeRepository({ milkSnapshot }, { throw failure })
      val expected = RecipeRequestResult.Failure(RecipeFailure(reason))
      val result = inventory.suggestRecipes()
      assertEquals(expected, result)
      assertFalse(result.toString().contains("private"))
      assertEquals(1, reads)
      assertEquals(expected, service.suggestRecipes())
    }
  }

  @Test
  fun cancellationPropagatesDuringInventoryAndServiceCalls() = runTest {
    for (duringInventory in listOf(true, false)) {
      val entered = CompletableDeferred<Unit>()
      var cancelled = false
      val pending: suspend () -> Nothing = {
        entered.complete(Unit)
        try {
          awaitCancellation()
        } finally {
          cancelled = true
        }
      }
      val repo =
          FirebaseRecipeRepository(
              { if (duringInventory) pending() else milkSnapshot },
              { pending() },
              diagnostic = { _, _ -> })
      val job = launch {
        repo.suggestRecipes()
        fail("Cancellation must not become a result")
      }
      entered.await()
      job.cancelAndJoin()
      assertTrue(cancelled)
    }
    val request = async {
      FirebaseRecipeRepository({ throw CancellationException() }, { error("No provider call") })
          .suggestRecipes()
    }
    runCurrent()
    assertTrue(request.isCancelled)
  }

  @Test
  fun cancelledNonCooperativeResponseIsNeverPublished() = runTest {
    val entered = CompletableDeferred<Unit>()
    val response = CompletableDeferred<Any?>()
    var published = false
    val repo =
        FirebaseRecipeRepository(
            { milkSnapshot },
            {
              withContext(NonCancellable) {
                entered.complete(Unit)
                response.await()
              }
            },
            diagnostic = { _, _ -> })
    val job = launch {
      repo.suggestRecipes()
      published = true
    }
    entered.await()
    job.cancel()
    response.complete(mapOf("recipes" to listOf(row())))
    job.join()
    assertFalse(published)
  }

  @Test
  fun emptyFridgeDoesNotInitializeFirebaseFunctions() = runTest {
    val items = mock(ItemRepository::class.java)
    `when`(items.getFridgeItemsFromServer("home", "alice")).thenReturn(emptyList())
    val repository =
        FirebaseRecipeRepository(
            { error("An empty fridge must not initialize the service SDK") },
            expiryProvider(items),
            "home",
            "alice")
    assertEquals(RecipeRequestResult.EmptyInventory, repository.suggestRecipes())
  }

  @Test
  fun productionAdapterUsesProviderAndKeepsHouseholdAndUserBound() = runTest {
    val items = mock(ItemRepository::class.java)
    val functions = mock(FirebaseFunctions::class.java)
    val callable = mock(HttpsCallableReference::class.java)
    `when`(functions.getHttpsCallable("suggestRecipes")).thenReturn(callable)
    val wire =
        mapOf(
            "recipes" to
                listOf(
                    row() +
                        mapOf(
                            "matchingIngredientCount" to 1,
                            "usedIngredients" to listOf(mapOf("name" to "milk")))))
    val result = HttpsCallableResult::class.java.getConstructor(Any::class.java).newInstance(wire)
    `when`(callable.call(any())).thenReturn(Tasks.forResult(result))
    val provider = expiryProvider(items)
    for ((user, home) in listOf("alice" to "home", "alice" to "other", "bob" to "home")) {
      `when`(items.getFridgeItemsFromServer(home, user))
          .thenReturn(
              listOf(
                  Item(
                      id = "milk",
                      name = " Milk ",
                      ownerId = user,
                      householdId = home,
                      expirationDate = ExpirationDates.toDate(LocalDate.now().plusDays(1)),
                  )))
      val actual =
          FirebaseRecipeRepository({ functions }, provider, home, user).suggestRecipes()
              as RecipeRequestResult.Success
      assertTrue(actual.recipes.single().usesExpiringIngredients)
      verify(items).getFridgeItemsFromServer(home, user)
    }
    verify(callable, times(2))
        .call(
            mapOf(
                "householdId" to "home",
                "ingredients" to listOf("milk"),
                RESULT_LIMIT_PARAMETER to RECIPE_RESULT_LIMIT))
    verify(callable)
        .call(
            mapOf(
                "householdId" to "other",
                "ingredients" to listOf("milk"),
                RESULT_LIMIT_PARAMETER to RECIPE_RESULT_LIMIT))
  }

  /** Valid indexes use all visible stocks for a deduplicated name and preserve response order. */
  @Test
  fun productionAdapterUsesAuthoritativeIndexesWithoutExtraCallsOrWrites() = runTest {
    val items = mock(ItemRepository::class.java)
    val preferences = mock(ExpirationPreferencesRepository::class.java)
    val functions = mock(FirebaseFunctions::class.java)
    val callable = mock(HttpsCallableReference::class.java)
    val pomes = Item(id = "fresh", name = "Pomes", ownerId = "alice", householdId = "home")
    val expired =
        pomes.copy(
            id = "expired",
            name = " POMES ",
            expirationDate = ExpirationDates.toDate(LocalDate.now().minusDays(1)),
        )
    `when`(items.getFridgeItemsFromServer("home", "alice"))
        .thenReturn(listOf(pomes, expired, pomes.copy(id = "cream", name = "Cream")))
    `when`(preferences.get("alice")).thenReturn(ExpirationPreferences())
    `when`(functions.getHttpsCallable("suggestRecipes")).thenReturn(callable)

    fun indexedRow(id: String, usedName: String, indexes: List<Int>) =
        row() +
            mapOf(
                "id" to id,
                "matchingIngredientCount" to 1,
                "usedIngredients" to listOf(mapOf("name" to usedName)),
                "matchedIngredientIndexesV1" to indexes,
            )
    val wire =
        mapOf(
            "recipes" to
                listOf(
                    indexedRow("20", "pomes", listOf(0)),
                    indexedRow("22", "apples", listOf(0, 1)),
                    indexedRow("24", "pomes", emptyList()),
                    indexedRow("21", "apple", listOf(1)),
                ))
    val result = HttpsCallableResult::class.java.getConstructor(Any::class.java).newInstance(wire)
    `when`(callable.call(any())).thenReturn(Tasks.forResult(result))

    val provider =
        RecipeIngredientExpiryProvider(
            RecipeIngredientProvider(items), ExpirationPreferencesProvider(preferences))
    val recipes =
        (FirebaseRecipeRepository({ functions }, provider, "home", "alice").suggestRecipes()
                as RecipeRequestResult.Success)
            .recipes
    assertEquals(listOf("20", "22", "24", "21"), recipes.map { it.id })
    assertEquals(listOf(false, true, false, true), recipes.map { it.usesExpiringIngredients })
    assertEquals(
        listOf("pomes", "apples", "pomes", "apple"),
        recipes.map { it.usedIngredients.single().name })
    verify(items).getFridgeItemsFromServer("home", "alice")
    verify(preferences).get("alice")
    verify(functions).getHttpsCallable("suggestRecipes")
    verify(callable)
        .call(
            mapOf(
                "householdId" to "home",
                "ingredients" to listOf("cream", "pomes"),
                RESULT_LIMIT_PARAMETER to RECIPE_RESULT_LIMIT))
    verifyNoMoreInteractions(items, preferences, functions, callable)
  }

  @Test
  fun publicConstructorExplicitlyUsesSafeProductionLogger() = runTest {
    val items = mock(ItemRepository::class.java)
    `when`(items.getFridgeItemsFromServer("home", "alice"))
        .thenReturn(
            listOf(Item(id = "milk", name = "Milk", ownerId = "alice", householdId = "home")))
    val functions = mock(FirebaseFunctions::class.java)
    val callable = mock(HttpsCallableReference::class.java)
    `when`(functions.getHttpsCallable("suggestRecipes")).thenReturn(callable)
    val wire = mapOf("recipes" to listOf(row() + ("missingIngredients" to listOf(" "))))
    val result = HttpsCallableResult::class.java.getConstructor(Any::class.java).newInstance(wire)
    `when`(callable.call(any())).thenReturn(Tasks.forResult(result))
    val actual =
        FirebaseRecipeRepository({ functions }, expiryProvider(items), "home", "alice")
            .suggestRecipes() as RecipeRequestResult.Success
    assertTrue(actual.recipes.single().missingIngredients.isEmpty())
    val logs = ShadowLog.getLogsForTag(RECIPE_DIAGNOSTIC_TAG)
    assertTrue(
        logs.any { it.msg == "recipeId=12 reason=${RecipeDiagnosticReason.INVALID_NAME.value}" })
  }

  @Test
  fun emptyInventoryFailedRefreshAndNoMatchesUseFreshReadsAndNeverWrite() = runTest {
    val items = mock(ItemRepository::class.java)
    val stock = Item(id = "rice", name = "Rice", ownerId = "alice", householdId = "home")
    `when`(items.getFridgeItemsFromServer("home", "alice"))
        .thenReturn(emptyList(), listOf(stock), listOf(stock))
    val provider = expiryProvider(items)
    var requests = 0
    val repo =
        FirebaseRecipeRepository(
            { provider.ingredients("home", "alice") },
            {
              if (requests++ == 0) throw IOException("private inventory")
              mapOf("recipes" to emptyList<Any>())
            })
    assertEquals(RecipeRequestResult.EmptyInventory, repo.suggestRecipes())
    assertEquals(0, requests)
    val failure = repo.suggestRecipes()
    assertEquals(RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.NETWORK)), failure)
    assertFalse(failure.toString().contains("private"))
    assertEquals(RecipeRequestResult.Success(emptyList()), repo.suggestRecipes())
    assertEquals(2, requests)
    verify(items, times(3)).getFridgeItemsFromServer("home", "alice")
    verifyNoMoreInteractions(items)
  }

  @Test
  fun boundedInventoryRequestTimeoutNeverCallsTheProvider() = runTest {
    val repo =
        FirebaseRecipeRepository({ awaitCancellation() }, { throw AssertionError("Must not call") })
    assertEquals(
        RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.TIMEOUT)),
        repo.suggestRecipes())
    assertEquals(RECIPE_REQUEST_TIMEOUT_MILLIS, currentTime)
  }

  @Test
  fun missingOrNonNumericIdsAndCountsAreMalformed() = runTest {
    val malformed = RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.MALFORMED))
    val invalidRows =
        listOf(
            row() - "id",
            row() + ("id" to 12),
            row() - "matchingIngredientCount",
            row() + ("matchingIngredientCount" to "2"),
            row() + ("missingIngredientCount" to Double.POSITIVE_INFINITY))
    for (invalid in invalidRows) assertEquals(
        malformed, repository(mapOf("recipes" to listOf(invalid))).suggestRecipes())
  }

  /** A cancellation raised while decoding must not be reported as a malformed response. */
  @Test
  fun cancellationDuringDecodingPropagatesInsteadOfMalformed() = runTest {
    val wire =
        row() +
            mapOf(
                "missingIngredientCount" to 1,
                "missingIngredients" to listOf(" "),
            )
    val repo =
        FirebaseRecipeRepository(
            { milkSnapshot },
            { mapOf("recipes" to listOf(wire)) },
            diagnostic = { _, _ -> throw CancellationException("cancelled") })
    try {
      repo.suggestRecipes()
      fail("Cancellation must not become a result")
    } catch (expected: CancellationException) {
      assertEquals("cancelled", expected.message)
    }
  }

  /** A blank expiring name is dropped from legacy matching; real expiring names still match. */
  @Test
  fun blankExpiringNamesAreDroppedFromLegacyMatching() = runTest {
    val snapshot =
        listOf(
            IngredientWithExpiry(
                AvailableIngredient("blank", " ", null), IngredientExpiryStatus.EXPIRED),
            IngredientWithExpiry(
                AvailableIngredient("milk", "milk", null), IngredientExpiryStatus.EXPIRED))
    fun legacyRow(id: String, used: String) =
        row() +
            mapOf(
                "id" to id,
                "matchingIngredientCount" to 1,
                "usedIngredients" to listOf(mapOf("name" to used)))
    val recipes =
        (FirebaseRecipeRepository(
                    { snapshot },
                    {
                      mapOf("recipes" to listOf(legacyRow("12", "Milk"), legacyRow("13", "Eggs")))
                    },
                    diagnostic = { _, _ -> })
                .suggestRecipes() as RecipeRequestResult.Success)
            .recipes
    assertEquals(listOf(true, false), recipes.map { it.usesExpiringIngredients })
  }
}
