// Co-authored-by: OpenAI Codex <noreply@openai.com>
package com.android.sharemate.model.finance

import java.time.Instant

/**
 * A recorded reimbursement from [payerId] to [recipientId], in [FinanceAmounts.CURRENCY_CODE]
 * cents.
 *
 * [id] is the stable operation identity. Retain the entire record across retries and process
 * recreation; a new ID represents a deliberate new payment. This records a reported reimbursement,
 * not a bank transfer. Client-side validation provides no authorization guarantee.
 */
data class Settlement(
    val id: String,
    val householdId: String,
    val payerId: String,
    val recipientId: String,
    val amountCents: Long,
    /** Server creation time for the new direct-write shape; null on legacy records. */
    val createdAt: Instant? = null,
    /** Non-null while this reimbursement is voided. */
    val voidedAt: Instant? = null,
) {
  /** Compares the original payment independently of server timestamps and later voiding. */
  internal fun matchesOperation(other: Settlement): Boolean =
      id == other.id &&
          householdId == other.householdId &&
          payerId == other.payerId &&
          recipientId == other.recipientId &&
          amountCents == other.amountCents

  init {
    require(id.isNotBlank()) { "Settlement ID must not be blank" }
    require(householdId.isNotBlank()) { "Household ID must not be blank" }
    require(payerId.isNotBlank()) { "Payer ID must not be blank" }
    require(recipientId.isNotBlank()) { "Recipient ID must not be blank" }
    require(payerId != recipientId) { "A settlement must involve different users" }
    require(amountCents > 0) { "Settlement amount must be positive" }
  }
}
