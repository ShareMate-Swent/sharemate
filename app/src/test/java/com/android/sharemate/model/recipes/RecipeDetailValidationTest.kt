// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RecipeDetailValidationTest {
  @Test
  fun unusableOptionalNumbersAndUrlsPreserveTheRestOfTheRecipe() {
    val numbers = listOf(Double.NaN, Double.POSITIVE_INFINITY, -1, 0, 1.5, 2147483648L)
    val wire =
        detailWire() +
            mapOf(
                "ingredients" to numbers.take(3).map { mapOf("name" to "Rice", "amount" to it) },
                "sections" to
                    listOf(
                        mapOf("steps" to numbers.map { mapOf("number" to it, "text" to "Mix") })),
                "imageUrl" to "https://example.org/a b",
                "sourceUrl" to "https://example.org/" + "a".repeat(2048),
                "partial" to true,
            )
    val recipe = decodeRecipeDetail(wire, "12")
    assertEquals(List(3) { RecipeDetailIngredient("Rice", null, null, null) }, recipe.ingredients)
    assertEquals(List(6) { RecipeDetailStep(null, "Mix") }, recipe.sections.single().steps)
    assertNull(recipe.imageUrl)
    assertNull(recipe.sourceUrl)
    assertEquals(true, recipe.partial)
  }

  @Test
  fun malformedNestedRowsAndOversizedIngredientListsRejectTheEntireDetail() {
    val malformedFields =
        listOf(
            "ingredients" to List(251) { mapOf("name" to "Rice") },
            "ingredients" to listOf("Rice"),
            "ingredients" to listOf(mapOf("name" to "a".repeat(201))),
            "sections" to listOf("Sauce"),
            "sections" to listOf(mapOf("steps" to listOf("Mix"))),
            "sections" to listOf(mapOf("steps" to listOf(mapOf("text" to 12)))),
        )
    for (field in malformedFields) {
      assertThrows(RuntimeException::class.java) { decodeRecipeDetail(detailWire() + field, "12") }
    }
  }

  @Test
  fun blankHtmlStepsKeepReadableStepsIngredientsAndFallback() {
    for (readable in listOf(emptyList(), listOf("Mix"))) {
      val steps = listOf("<b> </b>") + readable
      val wire =
          detailWire(steps.map { mapOf("text" to it) }) + ("instructionText" to "<b>Stir</b>")
      val recipe = decodeRecipeDetail(wire, "12")
      assertEquals(readable, recipe.sections.single().steps.map { it.text })
      assertEquals(detailFixture().ingredients, recipe.ingredients)
      assertEquals("Stir", recipe.instructionText)
      assertEquals(true, recipe.partial)
    }
  }
}
