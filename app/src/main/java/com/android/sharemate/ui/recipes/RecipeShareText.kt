// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.recipes.RecipeDetail
import com.android.sharemate.model.recipes.RecipeDetailIngredient
import com.android.sharemate.model.recipes.recipeHttpsUrl
import java.text.NumberFormat
import java.util.Locale

/** Preserve tiny positive provider amounts without rounding them to zero. */
private const val MAX_AMOUNT_FRACTION_DIGITS = 340

/** Separates the parts of a shared recipe: title, ingredients, preparation and source. */
private const val PART_SEPARATOR = "\n\n"

/** Separates the lines inside one part of a shared recipe. */
private const val LINE_SEPARATOR = "\n"

/** Formats provider amounts for [locale] without rounding tiny positive amounts to zero. */
internal fun recipeAmountFormat(locale: Locale): NumberFormat =
    NumberFormat.getNumberInstance(locale).apply {
      maximumFractionDigits = MAX_AMOUNT_FRACTION_DIGITS
    }

/**
 * One ingredient as the details screen shows it: amount, unit and name, leaving out what the
 * provider did not give.
 */
internal fun recipeIngredientLine(
    ingredient: RecipeDetailIngredient,
    amountFormat: NumberFormat
): String =
    listOfNotNull(
            ingredient.amount?.let { amountFormat.format(it) }, ingredient.unit, ingredient.name)
        .joinToString(" ")

/**
 * Localized words of a shared recipe, read from the string resources by the screen.
 *
 * @property ingredients Heading of the ingredients part.
 * @property preparation Heading of the preparation part.
 * @property ingredient Turns one ingredient line into a list entry.
 * @property step Turns a step number and text into a numbered step.
 * @property source Turns the original recipe link into its line.
 */
internal data class RecipeShareLabels(
    val ingredients: String,
    val preparation: String,
    val ingredient: (String) -> String,
    val step: (Int, String) -> String,
    val source: (String) -> String,
)

/**
 * The plain text shared for [recipe]: its title, ingredients, preparation and HTTPS source link.
 *
 * A part the provider did not give is left out rather than shown empty: no ingredients means no
 * ingredients part, no steps falls back to the instruction text, and a source that is not HTTPS is
 * never shared. Steps keep their section and provider order.
 */
internal fun recipeShareText(
    recipe: RecipeDetail,
    labels: RecipeShareLabels,
    amountFormat: NumberFormat
): String =
    listOfNotNull(
            recipe.title,
            ingredientsPart(recipe, labels, amountFormat),
            preparationPart(recipe, labels),
            recipeHttpsUrl(recipe.sourceUrl)?.let(labels.source))
        .joinToString(PART_SEPARATOR)

private fun ingredientsPart(
    recipe: RecipeDetail,
    labels: RecipeShareLabels,
    amountFormat: NumberFormat
): String? {
  if (recipe.ingredients.isEmpty()) return null
  val lines = recipe.ingredients.map { labels.ingredient(recipeIngredientLine(it, amountFormat)) }
  return (listOf(labels.ingredients) + lines).joinToString(LINE_SEPARATOR)
}

private fun preparationPart(recipe: RecipeDetail, labels: RecipeShareLabels): String? {
  val lines =
      if (recipe.sections.any { it.steps.isNotEmpty() }) stepLines(recipe, labels)
      else listOfNotNull(recipe.instructionText?.takeIf { it.isNotBlank() })
  if (lines.isEmpty()) return null
  return (listOf(labels.preparation) + lines).joinToString(LINE_SEPARATOR)
}

private fun stepLines(recipe: RecipeDetail, labels: RecipeShareLabels): List<String> =
    recipe.sections.flatMap { section ->
      listOfNotNull(section.name) +
          section.steps.map { step -> step.number?.let { labels.step(it, step.text) } ?: step.text }
    }
