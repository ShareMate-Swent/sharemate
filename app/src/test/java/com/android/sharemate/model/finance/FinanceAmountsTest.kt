// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FinanceAmountsTest {
  @Test
  fun parsesGroupedExpenseAmountsAndRejectsInvalidAmounts() {
    val swiss = java.util.Locale.forLanguageTag("de-CH")
    val swissFrench = java.util.Locale.forLanguageTag("fr-CH")
    val us = java.util.Locale.US
    assertEquals(100050L, FinanceAmounts.parseExpenseCents("1,000.50", us))
    assertEquals(100000L, FinanceAmounts.parseExpenseCents("1'000", swiss))
    assertEquals(100000L, FinanceAmounts.parseExpenseCents("1 000", swissFrench))
    assertNull(FinanceAmounts.parseExpenseCents("10 00", swissFrench))
    assertNull(FinanceAmounts.parseExpenseCents("1 000", us))
    assertEquals(5000L, FinanceAmounts.parseExpenseCents("50,00", us))
    assertNull(FinanceAmounts.parseExpenseCents("12,34.50", us))
    assertNull(FinanceAmounts.parseExpenseCents("1,000.555", us))
    assertNull(FinanceAmounts.parseExpenseCents("1,000,000.01", us))
  }

  @Test
  fun positiveAmountsAreConvertedExactlyWithoutFloatingPointRounding() {
    val examples =
        mapOf(
            "0.01" to 1L,
            "0.1" to 10L,
            "1" to 100L,
            "1.0" to 100L,
            "12.50" to 1250L,
            " 12.50\t" to 1250L,
            "00012.50" to 1250L,
            "92233720368547758" to Long.MAX_VALUE - 7,
            "92233720368547758.06" to Long.MAX_VALUE - 1,
            "92233720368547758.07" to Long.MAX_VALUE)
    examples.forEach { (input, cents) ->
      assertEquals(input, cents, FinanceAmounts.parseCents(input))
    }
    assertEquals("CHF", FinanceAmounts.CURRENCY_CODE)
  }

  @Test
  fun invalidAndNonpositiveAmountsAreRejectedWithoutRoundingOrLocaleGuessing() {
    val invalid =
        listOf(
            "",
            " ",
            "0",
            "00",
            "0.0",
            "0.00",
            "-1.00",
            "+1.00",
            ".01",
            "1.",
            "0.001",
            "1.000",
            "1,00",
            "1,000.00",
            "1 000.00",
            "1e2",
            "NaN",
            "Infinity",
            "١.٠٠",
            "１.００",
            "1\n.00",
            "1.00CHF")
    invalid.forEach { assertNull(it, FinanceAmounts.parseCents(it)) }
  }

  @Test
  fun amountsAboveLongCentsOrWholeNumberCapacityAreRejected() {
    for (input in
        listOf(
            "92233720368547758.08",
            "92233720368547758.99",
            "92233720368547759",
            "9223372036854775808",
            "9".repeat(100))) {
      assertNull(input, FinanceAmounts.parseCents(input))
    }
  }

  @Test
  fun limitInputKeepsTextUpToTheLongestValidAmountAndCutsTheRest() {
    val longestGrouped = "1’000’000.00"
    assertEquals(FinanceAmounts.MAX_INPUT_LENGTH, longestGrouped.length)
    assertEquals(longestGrouped, FinanceAmounts.limitInput(longestGrouped))
    assertEquals(longestGrouped, FinanceAmounts.limitInput(longestGrouped + "0"))
    assertEquals("", FinanceAmounts.limitInput(""))
    assertEquals("12.50", FinanceAmounts.limitInput("12.50"))
  }

  @Test
  fun limitInputCutsAHugePasteWithoutSplittingAnEmoji() {
    val pasted = "9".repeat(5_000)
    assertEquals(FinanceAmounts.MAX_INPUT_LENGTH, FinanceAmounts.limitInput(pasted).length)
    val emojis = "😀".repeat(FinanceAmounts.MAX_INPUT_LENGTH + 1)
    assertEquals("😀".repeat(FinanceAmounts.MAX_INPUT_LENGTH), FinanceAmounts.limitInput(emojis))
  }

  @Test
  fun everyValidGroupedAmountFitsInTheLimit() {
    val us = java.util.Locale.US
    val swiss = java.util.Locale.forLanguageTag("de-CH")
    assertEquals(100_000_000L, FinanceAmounts.parseExpenseCents("1,000,000.00", us))
    assertEquals(
        100_000_000L,
        FinanceAmounts.parseExpenseCents(FinanceAmounts.limitInput("1’000’000.00"), swiss))
  }
}
