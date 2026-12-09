// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.recipes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Exercises the optional V1 metadata at the callable decoder boundary. */
class MatchedIngredientIndexesV1Test {
  /** Accepts empty and sparse lists and the integral number representations of the callable. */
  @Test
  fun decodesValidPositions() {
    assertEquals(emptyList<Int>(), matchedIngredientIndexesV1(emptyList<Int>(), 0))
    assertEquals(emptyList<Int>(), matchedIngredientIndexesV1(emptyList<Int>(), 8))
    assertEquals(listOf(0, 2, 7), matchedIngredientIndexesV1(listOf<Any>(0L, 2.0, 7), 8))
  }

  /** Rejects the entire field even when an invalid entry follows a valid index. */
  @Test
  fun rejectsAbsentAndMalformedFields() {
    val invalid =
        listOf(
            null,
            0,
            "[0]",
            mapOf("0" to 0),
            listOf(-1),
            listOf(0, 8),
            listOf(0, 4_294_967_297L),
            listOf(0, 0),
            listOf(2, 0),
            listOf(0, "2"),
            listOf(0, true),
            listOf(0, null),
            listOf(0, 2.5),
            listOf(0, Double.NaN),
            listOf(0, Double.POSITIVE_INFINITY),
        )
    for (value in invalid) assertNull("Wire value: $value", matchedIngredientIndexesV1(value, 8))
  }
}
