// Co-authored-by: Claude Sonnet 5.5 <noreply@anthropic.com>
// Co-authored-by: OpenAI Codex <noreply@openai.com>
// Co-authored-by: Claude Opus 5.5 <noreply@anthropic.com>
package com.android.sharemate.model.finance

import com.android.sharemate.model.text.boundedEdit
import com.android.sharemate.model.text.exceeds
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * Current finance-model assumption: one household uses CHF, represented as two-decimal integer
 * cents. This is not a currency-conversion policy and does not change existing receipt storage.
 */
object FinanceAmounts {
  const val CURRENCY_CODE = "CHF"
  const val DECIMAL_SCALE = 2

  /** Written before a positive signed balance, so a credit never reads like a debt. */
  const val SIGN_POSITIVE = "+"

  /** Written before a negative signed balance. */
  const val SIGN_NEGATIVE = "-"

  /** A zero balance carries no sign. */
  const val SIGN_NONE = ""

  /** Separates the number from [CURRENCY_CODE] when the code follows it, as in `15.00 CHF`. */
  const val AMOUNT_CURRENCY_SEPARATOR = " "
  internal const val MAX_EXPENSE_CENTS = 100_000_000L
  internal const val CENTS_PER_UNIT = 100L
  private val INPUT = Regex("[0-9]+(?:\\.[0-9]{1,$DECIMAL_SCALE})?")

  /**
   * Longest amount text kept in a field. The largest amount has ten characters; the rest leaves
   * room for grouping separators, and any longer text can never be a valid amount.
   */
  internal const val MAX_INPUT_LENGTH = 20

  /**
   * The text a field keeps after the user typed or pasted [input]: without its outer spaces and
   * bounded. A text longer than [MAX_INPUT_LENGTH] stays visible but [parseCents] and
   * [parseExpenseCents] reject it, so the field reports an error and the user must correct it.
   */
  internal fun acceptInput(input: String): String = boundedEdit(input, MAX_INPUT_LENGTH)

  /** Checks the shared ledger amount limits for a new reimbursement. */
  internal fun isValidSettlementAmount(cents: Long): Boolean = cents in 1..MAX_EXPENSE_CENTS

  /** Parses localized CHF input, including correctly grouped amounts and either decimal key. */
  internal fun parseExpenseCents(input: String, locale: Locale): Long? {
    val symbols = DecimalFormatSymbols.getInstance(locale)
    val separator = symbols.groupingSeparator
    val trimmed = input.trim()
    if (trimmed.exceeds(MAX_INPUT_LENGTH)) return null
    val text =
        when {
          separator == '’' -> trimmed.replace('\'', separator)
          Character.isSpaceChar(separator) -> trimmed.replace(' ', separator)
          else -> trimmed
        }
    val group = Regex.escape(separator.toString())
    val decimal = Regex.escape(symbols.decimalSeparator.toString())
    val localized = Regex("(?:[0-9]+|[0-9]{1,3}(?:${group}[0-9]{3})+)(?:$decimal[0-9]{1,2})?")
    val normalized =
        if (localized.matches(text)) {
          text.replace(separator.toString(), "").replace(symbols.decimalSeparator, '.')
        } else {
          text.replace(',', '.')
        }
    return parseCents(normalized)?.takeIf { it <= MAX_EXPENSE_CENTS }
  }

  /**
   * Parses a positive payment amount exactly, returning null for invalid syntax or Long overflow.
   * Outer whitespace is trimmed; ASCII digits with an optional dot and one or two fractional digits
   * are accepted (e.g. `12`, `12.5`, `12.50`). Signs, grouping, commas and exponents are rejected.
   * Zero is invalid and no rounding occurs. A text longer than [MAX_INPUT_LENGTH] is invalid, even
   * when it is only leading zeros. Operation-specific limits are checked separately.
   */
  fun parseCents(input: String): Long? {
    val normalized = input.trim()
    if (normalized.exceeds(MAX_INPUT_LENGTH) || !INPUT.matches(normalized)) return null
    val parts = normalized.split('.', limit = 2)
    val whole = parts[0].toLongOrNull() ?: return null
    val fraction = if (parts.size == 1) 0L else parts[1].padEnd(DECIMAL_SCALE, '0').toLong()
    if (whole > (Long.MAX_VALUE - fraction) / CENTS_PER_UNIT) return null
    return (whole * CENTS_PER_UNIT + fraction).takeIf { it > 0 }
  }
}
