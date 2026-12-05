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
            { mapOf("recipes" to listOf(row(names))) },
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
            { mapOf("recipes" to listOf(wire)) },
            diagnostic = { id, reason -> diagnostics += id to reason },
        )
    val recipe = (repo.suggestRecipes() as RecipeRequestResult.Success).recipes.single()
    assertTrue(recipe.usesExpiresSoonIngredients)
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
      assertTrue(recipe(names, fresh).usesExpiresSoonIngredients)
    }
    for (names in
        listOf(
            emptyList(),
            listOf("milk powder"),
            listOf("onion"),
            listOf("milks"),
            listOf("rice"),
        )) {
      assertFalse(recipe(names, fresh).usesExpiresSoonIngredients)
    }
  }

  @Test
  fun noSomeAndOnlySoonUsageAndDuplicateStocksAreConservative() = runTest {
    val fresh =
        listOf(
            stock("a", "milk", IngredientExpiryStatus.EXPIRED),
            stock("b", "milk", IngredientExpiryStatus.EXPIRES_SOON),
            stock("c", "rice", IngredientExpiryStatus.NOT_EXPIRED_YET),
            stock("d", "onion", IngredientExpiryStatus.EXPIRES_SOON),
            stock("e", "egg", IngredientExpiryStatus.EXPIRED),
        )
    assertFalse(recipe(listOf("rice"), fresh).usesExpiresSoonIngredients)
    assertTrue(recipe(listOf("rice", "milk"), fresh).usesExpiresSoonIngredients)
    assertTrue(recipe(listOf("onion", "milk"), fresh).usesExpiresSoonIngredients)
    assertFalse(recipe(listOf("egg"), fresh).usesExpiresSoonIngredients)
    assertFalse(
        recipe(listOf("milk"), fresh.filter { it.status != IngredientExpiryStatus.EXPIRES_SOON })
            .usesExpiresSoonIngredients)
  }

  @Test
  fun realExpiryProviderSuppliesOneDatedSnapshotAndPreservesDuplicateNames() = runTest {
    val items = mock(ItemRepository::class.java)
    `when`(items.getFridgeItemsFromServer("home", "alice"))
        .thenReturn(
            listOf(
                Item(
                    "old",
                    "Milk",
                    ownerId = "alice",
                    householdId = "home",
                    expirationDate = ExpirationDates.toDate(today),
                ),
                Item(
                    "soon",
                    " Milk ",
                    ownerId = "alice",
                    householdId = "home",
                    expirationDate = ExpirationDates.toDate(today.plusDays(1)),
                ),
                Item("unknown", "Rice", ownerId = "alice", householdId = "home"),
            ))
    val provider =
        RecipeIngredientExpiryProvider(
            RecipeIngredientProvider(items),
            ExpirationPreferencesProvider(FakeExpirationPreferencesRepository()),
        )
    val repo =
        FirebaseRecipeRepository(
            { provider.ingredients("home", "alice", today) },
            { names ->
              assertEquals(listOf("milk", "rice"), names)
              mapOf("recipes" to listOf(row(listOf("milk")), row(listOf("rice")) + ("id" to "2")))
            },
            diagnostic = { _, _ -> },
        )
    val recipes = (repo.suggestRecipes() as RecipeRequestResult.Success).recipes
    assertTrue(recipes[0].usesExpiresSoonIngredients)
    assertFalse(recipes[1].usesExpiresSoonIngredients)
    verify(items, times(1)).getFridgeItemsFromServer("home", "alice")
  }

  @Test
  fun commonWholeNamePluralsMatchInBothDirections() = runTest {
    for ((singular, plural) in listOf("apple" to "apples", "egg" to "eggs", "onion" to "onions")) {
      for ((stockName, usedName) in listOf(singular to plural, plural to singular)) {
        val fresh = listOf(stock("a", stockName, IngredientExpiryStatus.EXPIRES_SOON))
        assertTrue(recipe(listOf(usedName), fresh).usesExpiresSoonIngredients)
        assertFalse(recipe(listOf("green $usedName"), fresh).usesExpiresSoonIngredients)
      }
    }
  }

  @Test
  fun malformedUsageDegradesOnlyItsCardAndLegacyAbsenceIsQuiet() = runTest {
    val diagnostic = mutableListOf<Pair<String, RecipeDiagnosticReason>>()
    val fresh = listOf(stock("milk", "milk", IngredientExpiryStatus.EXPIRES_SOON))
    val good = row(listOf(" milk ")) + ("id" to "good")
    val legacy = (row(listOf("milk")) - "usedIngredients") + ("id" to "legacy")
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
              { mapOf("recipes" to listOf(good, badRow, legacy)) },
              { id, why -> diagnostic += id to why },
          )
      val cards = (repository.suggestRecipes() as RecipeRequestResult.Success).recipes
      assertEquals(listOf("good", "1", "legacy"), cards.map { it.id })
      assertEquals(listOf(true, false, false), cards.map { it.usesExpiresSoonIngredients })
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
              {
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
              { withContext(NonCancellable) { response.await() } },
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
  fun noSoonOrEmptyInventoryNeverInventsPriorityOrRequests() = runTest {
    val fresh = listOf(stock("a", "milk", IngredientExpiryStatus.EXPIRED))
    assertFalse(recipe(listOf("milk"), fresh).usesExpiresSoonIngredients)
    val empty =
        FirebaseRecipeRepository(
            { emptyList() },
            { error("No HTTP for empty fridge") },
            diagnostic = { _, _ -> },
        )
    assertEquals(RecipeRequestResult.Success(emptyList()), empty.suggestRecipes())
  }
}
