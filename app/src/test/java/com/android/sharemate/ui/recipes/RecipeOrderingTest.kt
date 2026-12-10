// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.recipes.RecipeSuggestion
import org.junit.Assert.*
import org.junit.Test

class RecipeOrderingTest {
  private fun recipe(id: String, matching: Int, missing: Int) =
      RecipeSuggestion(id, id, null, matching, missing)

  private fun order(vararg recipes: RecipeSuggestion) =
      bestMatchesFirst(recipes.toList()).map { it.id }

  @Test
  fun largeRecipeWithBetterShareBeatsTinyRecipeWithFewerMissing() {
    // 8/11 = 73% must rank above 1/3 = 33%, even though it has more missing ingredients.
    assertEquals(listOf("big", "tiny"), order(recipe("tiny", 1, 2), recipe("big", 8, 3)))
  }

  @Test
  fun reportedProblemOneMatchingTwoMissingIsNoLongerFirst() {
    assertEquals(
        listOf("four-of-five", "six-of-eight", "one-of-three"),
        order(
            recipe("one-of-three", 1, 2),
            recipe("six-of-eight", 6, 2),
            recipe("four-of-five", 4, 1)))
  }

  @Test
  fun fullMatchesRankFirstAndMoreMatchedIngredientsWin() {
    assertEquals(
        listOf("full-ten", "full-three", "full-one", "almost"),
        order(
            recipe("almost", 9, 1),
            recipe("full-one", 1, 0),
            recipe("full-ten", 10, 0),
            recipe("full-three", 3, 0)))
  }

  @Test
  fun equalSharesPreferMoreMatchedIngredients() {
    // 1/2, 2/4 and 3/6 are all 50%: the larger matched count comes first.
    assertEquals(
        listOf("three-six", "two-four", "one-two"),
        order(recipe("one-two", 1, 1), recipe("two-four", 2, 2), recipe("three-six", 3, 3)))
  }

  @Test
  fun identicalCountsPreserveRepositoryOrderWithoutMutatingInput() {
    val input = listOf(recipe("a", 2, 2), recipe("b", 2, 2), recipe("c", 2, 2))
    val before = input.toList()
    assertEquals(listOf("a", "b", "c"), bestMatchesFirst(input).map { it.id })
    assertEquals(before, input)
  }

  @Test
  fun zeroMatchingRecipesRankLastInRepositoryOrder() {
    assertEquals(
        listOf("some", "none-a", "none-b", "empty"),
        order(
            recipe("none-a", 0, 4),
            recipe("some", 1, 9),
            recipe("none-b", 0, 1),
            recipe("empty", 0, 0)))
  }

  @Test
  fun emptySingletonAndAlreadyOrderedInputsRetainTheirOrder() {
    assertTrue(bestMatchesFirst(emptyList()).isEmpty())
    for ((matching, missing) in listOf(0 to 0, 0 to 1, 1 to 0, 1 to 8)) {
      val single = listOf(recipe("single", matching, missing))
      assertEquals(single, bestMatchesFirst(single))
    }
    val ordered = listOf(recipe("full", 3, 0), recipe("most", 4, 1), recipe("some", 1, 8))
    assertEquals(ordered, bestMatchesFirst(ordered))
  }

  @Test
  fun largeCountsDoNotOverflowTheShareComparison() {
    val huge = Int.MAX_VALUE
    assertEquals(
        listOf("huge-full", "huge-half"),
        order(recipe("huge-half", huge, huge), recipe("huge-full", huge, 0)))
  }
}
