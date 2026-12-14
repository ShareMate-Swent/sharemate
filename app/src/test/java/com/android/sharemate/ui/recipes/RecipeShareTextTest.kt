// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.ui.recipes

import com.android.sharemate.model.recipes.RecipeDetail
import com.android.sharemate.model.recipes.RecipeDetailIngredient
import com.android.sharemate.model.recipes.RecipeDetailSection
import com.android.sharemate.model.recipes.RecipeDetailStep
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class RecipeShareTextTest {
  private val labels =
      RecipeShareLabels(
          ingredients = "Ingredients",
          preparation = "Preparation",
          ingredient = { "• $it" },
          step = { number, text -> "$number. $text" },
          source = { "Original recipe: $it" })

  private val amounts = recipeAmountFormat(Locale.US)

  private val soup =
      RecipeDetail(
          id = "12",
          title = "Soup",
          imageUrl = null,
          ingredients =
              listOf(
                  RecipeDetailIngredient("rice", 2.0, "cups", "2 cups rice"),
                  RecipeDetailIngredient("salt", null, null, null)),
          sections =
              listOf(
                  RecipeDetailSection(
                      "Sauce", listOf(RecipeDetailStep(1, "Mix"), RecipeDetailStep(2, "Rest"))),
                  RecipeDetailSection(null, listOf(RecipeDetailStep(null, "Serve")))),
          instructionText = "Ignored when there are steps",
          sourceUrl = "https://example.org/soup",
          partial = false)

  private fun share(recipe: RecipeDetail) = recipeShareText(recipe, labels, amounts)

  @Test
  fun completeRecipeSharesEveryPartInProviderOrder() {
    assertEquals(
        """
        Soup

        Ingredients
        • 2 cups rice
        • salt

        Preparation
        Sauce
        1. Mix
        2. Rest
        Serve

        Original recipe: https://example.org/soup
        """
            .trimIndent(),
        share(soup))
  }

  @Test
  fun withoutStepsTheInstructionTextIsShared() {
    val recipe =
        soup.copy(
            sections = listOf(RecipeDetailSection("Sauce", emptyList())),
            instructionText = "Mix and rest")

    assertEquals(
        """
        Soup

        Ingredients
        • 2 cups rice
        • salt

        Preparation
        Mix and rest

        Original recipe: https://example.org/soup
        """
            .trimIndent(),
        share(recipe))
  }

  @Test
  fun missingPartsAreLeftOutInsteadOfSharedEmpty() {
    val recipe =
        soup.copy(
            ingredients = emptyList(),
            sections = emptyList(),
            instructionText = null,
            sourceUrl = null)

    assertEquals("Soup", share(recipe))
  }

  @Test
  fun blankInstructionTextIsLeftOut() {
    val recipe = soup.copy(sections = emptyList(), instructionText = "  ", sourceUrl = null)

    assertEquals("Soup\n\nIngredients\n• 2 cups rice\n• salt", share(recipe))
  }

  @Test
  fun sourceThatIsNotHttpsIsNeverShared() {
    for (url in listOf("http://example.org/soup", "javascript:alert(1)", "https://", "")) {
      val text = share(soup.copy(sourceUrl = url))
      assertEquals(url, false, text.contains("Original recipe"))
    }
  }

  @Test
  fun ingredientLineMatchesTheDetailsScreen() {
    assertEquals(
        "0.0001 g yeast",
        recipeIngredientLine(RecipeDetailIngredient("yeast", 0.0001, "g", null), amounts))
    assertEquals(
        "3 eggs", recipeIngredientLine(RecipeDetailIngredient("eggs", 3.0, null, null), amounts))
    assertEquals(
        "pinch salt",
        recipeIngredientLine(RecipeDetailIngredient("salt", null, "pinch", null), amounts))
  }

  @Test
  fun amountsFollowTheLocale() {
    val line =
        recipeIngredientLine(
            RecipeDetailIngredient("milk", 1.5, "l", null), recipeAmountFormat(Locale.GERMANY))

    assertEquals("1,5 l milk", line)
  }
}
