// Co-authored-by: Codex
// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.receipt

import java.time.LocalDate

/** Reviewable rows and the purchase day printed on the receipt, when recognized. */
data class ReceiptReadResult(val items: List<ReceiptItem>, val purchasedOn: LocalDate? = null)

/** Reads reviewable products from a local image URI without exposing Android APIs to callers. */
fun interface ReceiptReader {
  /**
   * Returns extracted products with row totals (null when ambiguous), or an empty list if
   * unreadable; failures propagate to the caller.
   */
  suspend fun read(uri: String): List<ReceiptItem>

  /** Reads products and any recognized purchase day from the same scan. */
  suspend fun readReceipt(uri: String): ReceiptReadResult = ReceiptReadResult(read(uri))
}
