// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import com.android.sharemate.model.item.*
import com.android.sharemate.model.user.*
import java.time.LocalDate
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.*

@OptIn(ExperimentalCoroutinesApi::class)
class RecipeExpiryMatchingTest {
  private val today = LocalDate.of(2026, 11, 27)

  private fun stock(id: String, name: String, status: IngredientExpiryStatus) =
      IngredientWithExpiry(AvailableIngredient(id, name, null), status)

  private fun row(names: List<String>) =
      mapOf(
          "id" to "1",
          "title" to "Milk soup",
          "matchingIngredientCount" to names.size,
          "missingIngredientCount" to 0,
          "usedIngredients" to names.map { mapOf("name" to it) },
      )

  private suspend fun recipe(
      names: List<String>,
      fresh: List<IngredientWithExpiry>,
  ): RecipeSuggestion {
    val repo =
        FirebaseRecipeRepository(
            { fresh },
            { _, _ -> mapOf("recipes" to listOf(row(names))) },
            diagnostic = { _, _ -> },
        )
    return (repo.suggestRecipes() as RecipeRequestResult.Success).recipes.single()
  }

  @Test
  fun degradedMissingNamesPreserveStructuredUsageAndExpiryPriority() = runTest {
    val diagnostics = mutableListOf<Pair<String, RecipeDiagnosticReason>>()
    val fresh = listOf(stock("a", "milk", IngredientExpiryStatus.EXPIRES_SOON))
    val wire =
        row(listOf("milk")) +
            mapOf("missingIngredientCount" to 1, "missingIngredients" to listOf(12))
    val repo =
        FirebaseRecipeRepository(
            { fresh },
            { _, _ -> mapOf("recipes" to listOf(wire)) },
            diagnostic = { id, reason -> diagnostics += id to reason },
        )
    val recipe = (repo.suggestRecipes() as RecipeRequestResult.Success).recipes.single()
    assertTrue(recipe.usesExpiringIngredients)
    assertEquals(listOf(UsedRecipeIngredient("milk")), recipe.usedIngredients)
    assertEquals(1, recipe.missingIngredientCount)
    assertTrue(recipe.missingIngredients.isEmpty())
    assertEquals(listOf("1" to RecipeDiagnosticReason.INVALID_NAME), diagnostics)
  }

  @Test
  fun exactAndNormalizedNamesMatchButSimilarNamesAndTitlesDoNot() = runTest {
    val fresh =
        listOf(
            stock("a", "milk", IngredientExpiryStatus.EXPIRES_SOON),
            stock("b", "green onion", IngredientExpiryStatus.EXPIRES_SOON),
        )
    for (names in listOf(listOf("milk"), listOf(" ＭＩＬＫ "), listOf(" GREEN\u00a0  ONION "))) {
      assertTrue(recipe(names, fresh).usesExpiringIngredients)
    }
    for (names in
        listOf(
            emptyList(),
            listOf("milk powder"),
            listOf("onion"),
            listOf("milks"),
            listOf("rice"),
        )) {
      assertFalse(recipe(names, fresh).usesExpiringIngredients)
    }
  }

  @Test
  fun noSomeAndOnlyExpiringUsageIncludesExpiredOnlyMatches() = runTest {
    val fresh =
        listOf(
            stock("a", "milk", IngredientExpiryStatus.EXPIRED),
            stock("b", "milk", IngredientExpiryStatus.EXPIRES_SOON),
            stock("c", "rice", IngredientExpiryStatus.NOT_EXPIRED_YET),
            stock("d", "onion", IngredientExpiryStatus.EXPIRES_SOON),
            stock("e", "egg", IngredientExpiryStatus.EXPIRED),
        )
    assertFalse(recipe(listOf("rice"), fresh).usesExpiringIngredients)
    assertTrue(recipe(listOf("rice", "milk"), fresh).usesExpiringIngredients)
    assertTrue(recipe(listOf("onion", "milk"), fresh).usesExpiringIngredients)
    assertTrue(recipe(listOf("egg"), fresh).usesExpiringIngredients)
    assertTrue(
        recipe(listOf("milk"), fresh.filter { it.status != IngredientExpiryStatus.EXPIRES_SOON })
            .usesExpiringIngredients)
  }

  /** Absent and invalid metadata use the same conservative name match for the whole recipe. */
  @Test
  fun fallsBackToLegacyForAbsentAndInvalidIndexes() = runTest {
    val fresh =
        listOf(
            stock("a", "pomes", IngredientExpiryStatus.EXPIRED),
            stock("b", "cream", IngredientExpiryStatus.NOT_EXPIRED_YET),
            stock("c", "rice", IngredientExpiryStatus.NOT_EXPIRED_YET),
        )
    val fields =
        listOf<Map<String, Any?>>(emptyMap()) +
            listOf(
                    null,
                    1,
                    listOf(1, "2"),
                    listOf(1, 2.5),
                    listOf(-1, 1),
                    listOf(1, 3),
                    listOf(1, 1),
                    listOf(2, 1),
                )
                .map { mapOf("matchedIngredientIndexesV1" to it) }
    for (field in fields) {
      val repo =
          FirebaseRecipeRepository(
              { fresh },
              { _, _ ->
                mapOf(
                    "recipes" to
                        listOf(
                            row(listOf("POMES")) + field,
                            row(listOf("apples")) + field + ("id" to "2"),
                        ))
              },
              diagnostic = { _, _ -> },
          )
      val cards = (repo.suggestRecipes() as RecipeRequestResult.Success).recipes
      assertEquals(field.toString(), listOf(true, false), cards.map { it.usesExpiringIngredients })
    }
  }

  /** The indexed response uses the expiry captured when the request was sent. */
  @Test
  fun indexesUseTheRequestSnapshotWhenStockChangesInFlight() = runTest {
    val fresh =
        mutableListOf(
            stock("a", "pomes", IngredientExpiryStatus.EXPIRES_SOON),
            stock("b", "cream", IngredientExpiryStatus.NOT_EXPIRED_YET),
        )
    val sent = CompletableDeferred<List<String>>()
    val response = CompletableDeferred<Any?>()
    val repo =
        FirebaseRecipeRepository(
            { fresh },
            { names, _ ->
              sent.complete(names)
              response.await()
            },
            diagnostic = { _, _ -> },
        )
    val pending = async { repo.suggestRecipes() }
    assertEquals(listOf("cream", "pomes"), sent.await())
    fresh.clear()
    fresh.add(stock("c", "apple", IngredientExpiryStatus.NOT_EXPIRED_YET))
    response.complete(
        mapOf(
            "recipes" to
                listOf(row(listOf("apple")) + ("matchedIngredientIndexesV1" to listOf(1)))))
    val recipe = (pending.await() as RecipeRequestResult.Success).recipes.single()
    assertTrue(recipe.usesExpiringIngredients)
  }

  @Test
  fun singleSnapshotPrioritizesExpiryDayAndDayBeforeButExcludesDiscardedStock() = runTest {
    val items = mock(ItemRepository::class.java)
    fun item(id: String, name: String, days: Long) =
        Item(
            id,
            name,
            ownerId = "alice",
            householdId = "home",
            expirationDate = ExpirationDates.toDate(today.plusDays(days)))
    `when`(items.getFridgeItemsFromServer("home", "alice"))
        .thenReturn(
            listOf(
                item("today", "Milk", 0),
                item("duplicate", " Milk ", 20),
                item("tomorrow", "Egg", 1),
                item("beyond", "Onion", ExpirationPreferences.DEFAULT_SOON_DAYS.toLong() + 1),
                Item("unknown", "Rice", ownerId = "alice", householdId = "home"),
                item("discarded", "Pear", -1).copy(status = ItemStatus.DISCARDED),
            ))
    val provider =
        RecipeIngredientExpiryProvider(
            RecipeIngredientProvider(items),
            ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
        )
    val repo =
        FirebaseRecipeRepository(
            { provider.ingredients("home", "alice", today) },
            { names, _ ->
              assertEquals(listOf("egg", "milk", "onion", "rice"), names)
              val rows =
                  (names + listOf("pear", "eggs")).mapIndexed { index, name ->
                    row(listOf(name)) + ("id" to (index + 1).toString())
                  }
              mapOf("recipes" to rows)
            },
            diagnostic = { _, _ -> },
        )
    val recipes = (repo.suggestRecipes() as RecipeRequestResult.Success).recipes
    assertEquals(
        listOf(true, true, false, false, false, false), recipes.map { it.usesExpiringIngredients })
    verify(items, times(1)).getFridgeItemsFromServer("home", "alice")
  }

  @Test
  fun malformedUsageDegradesOnlyItsCardAndLegacyAbsenceIsQuiet() = runTest {
    val diagnostic = mutableListOf<Pair<String, RecipeDiagnosticReason>>()
    val fresh = listOf(stock("milk", "milk", IngredientExpiryStatus.EXPIRES_SOON))
    val good = row(listOf(" milk ")) + ("id" to "2")
    val legacy = (row(listOf("milk")) - "usedIngredients") + ("id" to "3")
    for ((bad, reason) in
        listOf(
            null to RecipeDiagnosticReason.USED_NOT_LIST,
            "milk" to RecipeDiagnosticReason.USED_NOT_LIST,
            emptyList<Any>() to RecipeDiagnosticReason.USED_COUNT_MISMATCH,
            listOf("milk") to RecipeDiagnosticReason.USED_INVALID_NAME,
            listOf(emptyMap<String, Any>()) to RecipeDiagnosticReason.USED_INVALID_NAME,
            listOf(mapOf("name" to "")) to RecipeDiagnosticReason.USED_INVALID_NAME,
            listOf(mapOf("name" to "x".repeat(201))) to RecipeDiagnosticReason.USED_INVALID_NAME,
        )) {
      diagnostic.clear()
      val badRow = row(listOf("milk")) + ("usedIngredients" to bad)
      val repository =
          FirebaseRecipeRepository(
              { fresh },
              { _, _ -> mapOf("recipes" to listOf(good, badRow, legacy)) },
              { id, why -> diagnostic += id to why },
          )
      val cards = (repository.suggestRecipes() as RecipeRequestResult.Success).recipes
      assertEquals(listOf("2", "1", "3"), cards.map { it.id })
      assertEquals(listOf(true, false, false), cards.map { it.usesExpiringIngredients })
      assertEquals(listOf(UsedRecipeIngredient("milk")), cards.first().usedIngredients)
      assertEquals(1, cards[1].matchingIngredientCount)
      assertEquals(listOf("1" to reason), diagnostic)
    }
  }

  @Test
  fun freshExpiryReadCancellationAndLateResponsesCannotPublishPriority() = runTest {
    var called = false
    val pending = async {
      FirebaseRecipeRepository(
              { awaitCancellation() },
              { _, _ ->
                called = true
                null
              },
              diagnostic = { _, _ -> },
          )
          .suggestRecipes()
    }
    runCurrent()
    pending.cancelAndJoin()
    assertFalse(called)
    val fresh = listOf(stock("a", "milk", IngredientExpiryStatus.EXPIRES_SOON))
    val response = CompletableDeferred<Any?>()
    var published = false
    val late = launch {
      FirebaseRecipeRepository(
              { fresh },
              { _, _ -> withContext(NonCancellable) { response.await() } },
              diagnostic = { _, _ -> },
          )
          .suggestRecipes()
      published = true
    }
    runCurrent()
    late.cancel()
    response.complete(mapOf("recipes" to listOf(row(listOf("milk")))))
    runCurrent()
    late.join()
    assertFalse(published)
  }

  @Test
  fun ordinaryOrEmptyInventoryNeverInventsPriorityOrRequests() = runTest {
    val fresh = listOf(stock("a", "milk", IngredientExpiryStatus.NOT_EXPIRED_YET))
    assertFalse(recipe(listOf("milk"), fresh).usesExpiringIngredients)
    val empty =
        FirebaseRecipeRepository(
            { emptyList() },
            { _, _ -> error("No HTTP for empty fridge") },
            diagnostic = { _, _ -> },
        )
    assertEquals(RecipeRequestResult.EmptyInventory, empty.suggestRecipes())
  }
}
