// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.ui.recipes

import java.text.Collator
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class RecipePresentationOptionTest {
  private fun collator() =
      Collator.getInstance(Locale.FRENCH).apply { strength = Collator.SECONDARY }

  private fun card(id: String, title: String) = RecipeCardData(id, title, null, 1, 0)

  @Test
  fun accentedTitlesSortWithTheirLettersInBothDirections() {
    val input = listOf(card("z", "Zucchini"), card("e", "Éclair"), card("a", "Apple"))
    assertEquals(
        listOf("a", "e", "z"),
        RecipePresentationOption.TITLE_ASCENDING.apply(input, collator()).map { it.id })
    assertEquals(
        listOf("z", "e", "a"),
        RecipePresentationOption.TITLE_DESCENDING.apply(input, collator()).map { it.id })
    assertEquals(listOf("z", "e", "a"), input.map { it.id })
  }

  @Test
  fun emptyAndCaseEquivalentTitlesKeepStableTies() {
    val input = listOf(card("e1", ""), card("a1", "apple"), card("a2", "APPLE"), card("e2", ""))
    assertEquals(
        listOf("e1", "e2", "a1", "a2"),
        RecipePresentationOption.TITLE_ASCENDING.apply(input, collator()).map { it.id })
    assertEquals(
        listOf("a1", "a2", "e1", "e2"),
        RecipePresentationOption.TITLE_DESCENDING.apply(input, collator()).map { it.id })
    for (option in RecipePresentationOption.entries) assertTrue(
        option.apply(emptyList(), collator()).isEmpty())
  }
}
