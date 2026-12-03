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
            { error("Do not read inventory twice") },
            { mapOf("recipes" to listOf(row(names))) },
            diagnostic = { _, _ -> },
            ingredientExpiry = { fresh },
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
            { error("No second inventory read") },
            { mapOf("recipes" to listOf(wire)) },
            diagnostic = { id, reason -> diagnostics += id to reason },
            ingredientExpiry = { fresh },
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
            { error("No second snapshot") },
            { names ->
              assertEquals(listOf("milk", "rice"), names)
              mapOf("recipes" to listOf(row(listOf("milk")), row(listOf("rice")) + ("id" to "2")))
            },
            diagnostic = { _, _ -> },
            ingredientExpiry = { provider.ingredients("home", "alice", today) },
        )
    val recipes = (repo.suggestRecipes() as RecipeRequestResult.Success).recipes
    assertTrue(recipes[0].usesExpiresSoonIngredients)
    assertFalse(recipes[1].usesExpiresSoonIngredients)
    verify(items, times(1)).getFridgeItemsFromServer("home", "alice")
  }

  @Test
  fun missingUsageIsUnknownAndMalformedUsageIsASafeServiceError() = runTest {
    val fresh = listOf(stock("milk", "milk", IngredientExpiryStatus.EXPIRES_SOON))
    suspend fun result(wire: Map<String, Any?>) =
        FirebaseRecipeRepository(
                { emptyList() },
                { mapOf("recipes" to listOf(wire)) },
                diagnostic = { _, _ -> },
                ingredientExpiry = { fresh },
            )
            .suggestRecipes()
    val legacy = result(row(listOf("milk")) - "usedIngredients") as RecipeRequestResult.Success
    assertFalse(legacy.recipes.single().usesExpiresSoonIngredients)
    for (bad in
        listOf(
            null,
            "milk",
            listOf("milk"),
            listOf(emptyMap<String, Any>()),
            listOf(mapOf("name" to "")),
            listOf(mapOf("name" to "x".repeat(201))),
            emptyList<Any>(),
        )) {
      assertEquals(
          RecipeRequestResult.Failure(RecipeFailure(RecipeFailureReason.MALFORMED)),
          result(row(listOf("milk")) + ("usedIngredients" to bad)),
      )
    }
  }

  @Test
  fun freshExpiryReadCancellationAndLateResponsesCannotPublishPriority() = runTest {
    var called = false
    val pending = async {
      FirebaseRecipeRepository(
              { emptyList() },
              {
                called = true
                null
              },
              diagnostic = { _, _ -> },
              ingredientExpiry = { awaitCancellation() },
          )
          .suggestRecipes()
    }
    runCurrent()
    pending.cancelAndJoin()
    assertFalse(called)
    val fresh = listOf(stock("a", "milk", IngredientExpiryStatus.EXPIRES_SOON))
    val response = CompletableDeferred<Any?>()
    val late = async {
      FirebaseRecipeRepository(
              { emptyList() },
              { withContext(NonCancellable) { response.await() } },
              diagnostic = { _, _ -> },
              ingredientExpiry = { fresh },
          )
          .suggestRecipes()
    }
    runCurrent()
    late.cancel()
    response.complete(mapOf("recipes" to listOf(row(listOf("milk")))))
    runCurrent()
    assertTrue(late.isCancelled)
  }

  @Test
  fun noSoonOrEmptyInventoryNeverInventsPriorityOrRequests() = runTest {
    val fresh = listOf(stock("a", "milk", IngredientExpiryStatus.EXPIRED))
    assertFalse(recipe(listOf("milk"), fresh).usesExpiresSoonIngredients)
    val empty =
        FirebaseRecipeRepository(
            { error("Wrong path") },
            { error("No HTTP for empty fridge") },
            diagnostic = { _, _ -> },
            ingredientExpiry = { emptyList() },
        )
    assertEquals(RecipeRequestResult.EmptyInventory, empty.suggestRecipes())
  }
}
