// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.recipes.RecipeSuggestion

/** Smallest ratio denominator, so a recipe reporting no ingredient at all ranks as a 0% match. */
private const val MIN_INGREDIENT_TOTAL = 1L

/** Ingredients of the recipe the provider reported, matched or missing. */
private fun RecipeSuggestion.ingredientTotal(): Long =
    maxOf(MIN_INGREDIENT_TOTAL, matchingIngredientCount.toLong() + missingIngredientCount)

/**
 * Highest share of matched ingredients first, compared by cross-multiplication so no rounding can
 * misorder two recipes. Equal shares put the recipe with more matched ingredients first.
 */
private val bestMatchComparator =
    Comparator<RecipeSuggestion> { first, second ->
      val byShare =
          (second.matchingIngredientCount.toLong() * first.ingredientTotal()).compareTo(
              first.matchingIngredientCount.toLong() * second.ingredientTotal())
      if (byShare != 0) byShare
      else second.matchingIngredientCount.compareTo(first.matchingIngredientCount)
    }

/**
 * Best matches first: descending share of matched ingredients (`matching / (matching + missing)`),
 * so 8 matched and 3 missing ranks above 1 matched and 2 missing. Full matches share the top rank
 * and are ordered by matched count. The stable sort preserves repository order for every remaining
 * tie; the title is not a tie-breaker. Returns a new list without mutating the repository response.
 * Applied once per successful request.
 */
internal fun bestMatchesFirst(recipes: List<RecipeSuggestion>): List<RecipeSuggestion> =
    recipes.sortedWith(bestMatchComparator)
