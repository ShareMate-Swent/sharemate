// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import org.junit.Assert.*
import org.junit.Test

class RecipePresentationTest {
  private val input =
      listOf(RecipeCardData("z", "Zulu", null, 1, 0), RecipeCardData("a", "Alpha", null, 1, 0))

  @Test
  fun selectionAppliesToSuccessAndClearingRestoresUnmodifiedResponseOrder() {
    val presentation = RecipePresentation()
    assertNull(presentation.selectedOption.value)
    presentation.select(RecipePresentationOption.TITLE_ASCENDING)
    assertEquals(RecipePresentationOption.TITLE_ASCENDING, presentation.selectedOption.value)
    assertEquals(
        listOf("a", "z"),
        (presentation.accept(RecipesUiState.Success(input)) as RecipesUiState.Success).recipes.map {
          it.id
        })
    presentation.select(null)
    assertEquals(input, presentation.present().recipes)
    assertEquals(listOf("z", "a"), input.map { it.id })
  }

  @Test
  fun acceptingErrorKeepsTheRetainedDefaultAndSelectedOption() {
    val presentation = RecipePresentation()
    presentation.accept(RecipesUiState.Success(input))
    presentation.select(RecipePresentationOption.TITLE_DESCENDING)
    val failure = RecipesUiState.Error(RecipesErrorReason.SERVICE)
    assertSame(failure, presentation.accept(failure))
    assertEquals(RecipePresentationOption.TITLE_DESCENDING, presentation.selectedOption.value)
    assertEquals(input, presentation.present().recipes)
    presentation.select(null)
    assertEquals(input, presentation.present().recipes)
  }

  @Test
  fun latestSuccessReplacesDefaultEvenWhenEmpty() {
    val presentation = RecipePresentation()
    presentation.accept(RecipesUiState.Success(input))
    presentation.select(RecipePresentationOption.TITLE_ASCENDING)
    presentation.accept(RecipesUiState.Success(emptyList()))
    presentation.select(null)
    assertTrue(presentation.present().recipes.isEmpty())
  }
}
