// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import com.android.sharemate.model.text.TextLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FinanceAmountsTest {
  @Test
  fun anAmountEditIsKeptTrimmedAndBoundedButAnOverflowStaysInvalid() {
    val limit = FinanceAmounts.MAX_INPUT_LENGTH
    val grouped = "1'000'000.00"
    assertEquals(grouped, FinanceAmounts.acceptInput(grouped))
    assertEquals("1".repeat(limit), FinanceAmounts.acceptInput("1".repeat(limit)))
    assertEquals(
        "1".repeat(limit * TextLimits.OVERFLOW_FACTOR),
        FinanceAmounts.acceptInput("1".repeat(100_000)))
    assertEquals("12.50", FinanceAmounts.acceptInput(" ".repeat(100_000) + "12.50 "))
    assertEquals("", FinanceAmounts.acceptInput(""))
    assertEquals(
        FinanceAmounts.MAX_EXPENSE_CENTS,
        FinanceAmounts.parseExpenseCents(grouped, java.util.Locale.forLanguageTag("de-CH")))
  }

  @Test
  fun aTooLongAmountIsInvalidInsteadOfReadAsAnotherAmount() {
    val us = java.util.Locale.US
    val meant = "0".repeat(19) + "123"
    val shown = FinanceAmounts.acceptInput(meant)

    // The pasted text stays visible, and neither parser reads it as CHF 1 or CHF 123.
    assertEquals(meant, shown)
    assertNull(FinanceAmounts.parseExpenseCents(shown, us))
    assertNull(FinanceAmounts.parseCents(shown))
    val huge = FinanceAmounts.acceptInput("0".repeat(100_000) + "123")
    assertNull(FinanceAmounts.parseExpenseCents(huge, us))
    assertNull(FinanceAmounts.parseCents(huge))
    val spaced = " ".repeat(10) + "12.99"
    assertEquals(1299L, FinanceAmounts.parseExpenseCents(FinanceAmounts.acceptInput(spaced), us))
  }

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
}
