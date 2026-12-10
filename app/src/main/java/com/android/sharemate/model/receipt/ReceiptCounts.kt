// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.receipt

internal const val MAX_SCANNED_QUANTITY = 99

private val bareLeadingCount = Regex("""^([1-9][0-9]*) """)

internal data class LeadingReceiptCount(val quantity: Int, val label: String)

/** Splits an unmarked leading count from a receipt label with normalized whitespace. */
internal fun leadingReceiptCount(name: String): LeadingReceiptCount? {
  val prefix = bareLeadingCount.find(name) ?: return null
  val quantity =
      prefix.groupValues[1].toIntOrNull()?.takeIf { it <= MAX_SCANNED_QUANTITY } ?: return null
  return LeadingReceiptCount(quantity, name.removePrefix(prefix.value))
}
