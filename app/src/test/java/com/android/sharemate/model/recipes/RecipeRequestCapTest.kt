// Co-authored-by: Claude Code <noreply@anthropic.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.recipes

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Issue #745: a fridge with more than 50 ingredients must not fail as an invalid request. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RecipeRequestCapTest {
  private fun names(count: Int, prefix: String = "item") =
      (0 until count).map { "$prefix%02d".format(it) }

  private fun stock(name: String, status: IngredientExpiryStatus = NOT_EXPIRING) =
      IngredientWithExpiry(AvailableIngredient("id-$name", name, null), status)

  /** Runs one request and returns the names sent to the backend and the decoded recipes. */
  private suspend fun request(
      snapshot: List<IngredientWithExpiry>,
      response: (List<String>) -> Any? = { mapOf("recipes" to emptyList<Any>()) },
  ): Pair<List<String>, RecipeRequestResult> {
    val sent = mutableListOf<List<String>>()
    val result =
        FirebaseRecipeRepository(
                { snapshot },
                { names ->
                  sent += names
                  response(names)
                },
                diagnostic = { _, _ -> })
            .suggestRecipes()
    return sent.single() to result
  }

  @Test
  fun listsAtOrBelowTheLimitAreSentUnchanged() {
    for (size in listOf(0, 1, MAX_RECIPE_REQUEST_INGREDIENTS - 1, MAX_RECIPE_REQUEST_INGREDIENTS)) {
      val input = names(size)
      assertEquals(input, input.capRequestNames(setOf("item00")))
    }
  }

  @Test
  fun justAboveTheLimitDropsTheAlphabeticallyLastNonExpiringName() {
    val input = names(MAX_RECIPE_REQUEST_INGREDIENTS + 1)
    assertEquals(input.dropLast(1), input.capRequestNames(emptySet()))
  }

  @Test
  fun expiringNamesAreKeptFirstAndTheResultStaysSorted() {
    val input = names(70)
    val expiring = setOf("item65", "item69")
    val capped = input.capRequestNames(expiring)
    assertEquals(MAX_RECIPE_REQUEST_INGREDIENTS, capped.size)
    assertTrue(capped.containsAll(expiring))
    assertEquals(names(48) + listOf("item65", "item69"), capped)
  }

  @Test
  fun moreExpiringNamesThanTheLimitStillRespectTheLimit() {
    val input = names(60)
    val capped = input.capRequestNames(input.toSet())
    assertEquals(input.take(MAX_RECIPE_REQUEST_INGREDIENTS), capped)
  }

  /** Fails without the fix: all 60 names were sent and the backend rejected the request. */
  @Test
  fun repositoryNeverSendsMoreThanTheBackendLimit() = runTest {
    val (sent, _) = request(names(60).map { stock(it) })
    assertEquals(names(MAX_RECIPE_REQUEST_INGREDIENTS), sent)
  }

  @Test
  fun duplicateStocksAreDeduplicatedBeforeCapping() = runTest {
    val all = names(MAX_RECIPE_REQUEST_INGREDIENTS)
    val (sent, _) = request((all + all.take(10)).map { stock(it) })
    assertEquals(all, sent)
  }

  @Test
  fun expiringFlagsUseTheIndexesOfTheCappedRequest() = runTest {
    val snapshot =
        names(60).map { stock(it) } +
            stock("zucchini", IngredientExpiryStatus.EXPIRED) +
            stock("yogurt", IngredientExpiryStatus.EXPIRES_SOON)
    fun row(id: String, used: String, index: Int) =
        mapOf(
            "id" to id,
            "title" to "Recipe $id",
            "matchingIngredientCount" to 1,
            "missingIngredientCount" to 0,
            "usedIngredients" to listOf(mapOf("name" to used)),
            "matchedIngredientIndexesV1" to listOf(index))
    val (sent, result) =
        request(snapshot) { names ->
          mapOf(
              "recipes" to
                  listOf(
                      row("1", "zucchini", names.indexOf("zucchini")),
                      row("2", "yogurt", names.indexOf("yogurt")),
                      row("3", "item00", names.indexOf("item00"))))
        }
    assertEquals(MAX_RECIPE_REQUEST_INGREDIENTS, sent.size)
    assertEquals(sent.sorted(), sent)
    assertEquals(names(48) + listOf("yogurt", "zucchini"), sent)
    val recipes = (result as RecipeRequestResult.Success).recipes
    assertEquals(listOf(true, true, false), recipes.map { it.usesExpiringIngredients })
  }

  @Test
  fun limitMatchesTheBackendCallable() {
    val backend = File("../functions/ingredient-limits.js").readText()
    val limit = Regex("""const MAX_INGREDIENTS = (\d+);""").find(backend)?.groupValues?.get(1)
    assertEquals(MAX_RECIPE_REQUEST_INGREDIENTS.toString(), limit)
  }

  /** The opt-in result limit and its request field must be the ones the callable accepts. */
  @Test
  fun resultLimitMatchesTheBackendCallable() {
    val gemini = File("../functions/gemini-recipes.js").readText()
    val limit = Regex("""const RESULT_LIMIT = (\d+);""").find(gemini)?.groupValues?.get(1)
    assertEquals(RECIPE_RESULT_LIMIT.toString(), limit)
    val recipes = File("../functions/recipes.js").readText()
    assertTrue(recipes.contains("RESULT_LIMIT: \"$RESULT_LIMIT_PARAMETER\""))
  }

  private companion object {
    val NOT_EXPIRING = IngredientExpiryStatus.NOT_EXPIRED_YET
  }
}
